package com.naury.framekit.video.headless

import android.content.Context
import android.net.Uri
import com.naury.framekit.android.export.CoroutineExportHandle
import com.naury.framekit.android.export.ExportHandle
import com.naury.framekit.android.export.ExportState
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.input.isSingleSource
import com.naury.framekit.android.output.AppFileOutputStore
import com.naury.framekit.android.output.OutputDelivery
import com.naury.framekit.android.output.OutputTarget
import com.naury.framekit.android.result.EditedMedia
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.android.source.SessionSourceRegistry
import com.naury.framekit.android.source.SourceLocation
import com.naury.framekit.core.audio.AudioLoudness
import com.naury.framekit.core.audio.AudioProject
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.validation.ValidationResult
import com.naury.framekit.core.video.AudioClip
import com.naury.framekit.core.video.AudioRole
import com.naury.framekit.core.video.TimeRangeUs
import com.naury.framekit.video.audio.WaveformExtractor
import com.naury.framekit.video.media3.AudioMixTrack
import com.naury.framekit.video.media3.AudioTrackMixer
import com.naury.framekit.video.source.VideoMetadataReader
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * 편집 화면 없이 소리 편집([AudioProject])을 M4A(AAC)로 저장하고, 조각 음량을 맞춘다. 음성 편집기와 같은 계산·섞기를 쓴다.
 *
 * ```
 * val processor = AudioProcessor(context)
 * val sources = uris.map { processor.open(EditorInput.UriSource(it)) }
 * val project = processor.normalize(processor.newProject(sources), sources)
 * val result = processor.startExport(project, sources, scope = lifecycleScope).awaitResult()
 * ```
 *
 * 섞기는 Media3 Transformer로 하므로 main looper가 있는 앱 프로세스에서 부른다.
 */
public class AudioProcessor @JvmOverloads constructor(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val registry = SessionSourceRegistry(appContext)
    private val reader = VideoMetadataReader(appContext, registry)
    private val outputStore = AppFileOutputStore(appContext)

    /**
     * 소리 원본(음성·음악, 영상이면 그 소리)을 연다.
     *
     * @throws FrameKitException 원본·형식 오류, `UriSource`·`FileSource`가 아니면 `INVALID_CONFIGURATION`.
     */
    public suspend fun open(input: EditorInput): AudioSource = withContext(ioDispatcher) {
        if (!input.isSingleSource) throw FrameKitException(EditorErrorCode.INVALID_CONFIGURATION, "Open one Uri or file at a time")
        val id = registry.register(input)
        val info = reader.readAudio(id)
        AudioSource(info.metadata, info, registry.location(id))
    }

    /** [sources]를 순서대로 이어 붙인 프로젝트. 모든 조각은 본 줄(`AudioRole.VOICE`)이고 원본 전체를 쓴다. */
    public fun newProject(sources: List<AudioSource>): AudioProject {
        var start = 0L
        val clips = sources.map { source ->
            val duration = source.metadata.durationUs ?: 0L
            AudioClip(UUID.randomUUID().toString(), source.metadata.id, TimeRangeUs(0, duration), start, role = AudioRole.VOICE).also { start += duration }
        }
        return AudioProject(clips)
    }

    /**
     * 조각마다 원본 크기를 재서 [AudioLoudness.TARGET_DB](−14 dBFS)가 되는 볼륨(`0..2`)을 넣는다. 가장 큰 소리가 −1 dBFS를 넘지 않게 덜
     * 키운다. 파형을 읽지 못했거나 소리가 거의 없는 조각, 20분이 넘는 원본은 그대로 둔다. 원본을 끝까지 읽으므로 시간이 걸린다.
     */
    public suspend fun normalize(project: AudioProject, sources: List<AudioSource>): AudioProject = withContext(ioDispatcher) {
        val byId = sources.associateBy { it.metadata.id }
        val levels = project.clips.map { it.source }.distinct().mapNotNull { id ->
            val source = byId[id] ?: return@mapNotNull null
            WaveformExtractor.extract(appContext, source.location.toUri())?.let { id to it.levels() }
        }.toMap()
        val duration = project.durationUs
        project.copy(clips = project.clips.map { clip -> levels[clip.source]?.let { AudioLoudness.match(clip, it, duration) }?.let { clip.copy(volume = it.volume) } ?: clip })
    }

    /**
     * [project]를 [scope]에서 바로 저장하기 시작한다.
     *
     * @param bitrate AAC 비트레이트(bps, 32 000..320 000).
     * @throws FrameKitException 프로젝트가 비었거나 [sources]에 없는 원본·범위 밖 구간·볼륨(`0..2` 밖)이 있으면 `INVALID_PROJECT`,
     *   비트레이트·저장 위치가 잘못됐으면 `INVALID_CONFIGURATION`. 저장 중의 실패는 handle로 전달된다.
     */
    @JvmOverloads
    public fun startExport(
        project: AudioProject,
        sources: List<AudioSource>,
        bitrate: Int = DEFAULT_BITRATE,
        scope: CoroutineScope,
        target: OutputTarget = OutputTarget.AppFile,
    ): ExportHandle {
        checkProject(project, sources)
        if (bitrate !in 32_000..320_000) throw FrameKitException(EditorErrorCode.INVALID_CONFIGURATION, "Bitrate must be in 32000..320000")
        if (target.validate() is ValidationResult.Invalid) throw FrameKitException(EditorErrorCode.INVALID_CONFIGURATION, "Invalid output target")
        val byId = sources.associateBy { it.metadata.id }
        return CoroutineExportHandle(scope) { report ->
            report(ExportState.Preparing)
            OutputDelivery.check(outputStore, target)
            val duration = project.durationUs
            val tracks = project.clips.map { clip -> AudioMixTrack(byId.getValue(clip.source).location.toUri(), clip, byId.getValue(clip.source).metadata.durationUs) }
            val partial = withContext(ioDispatcher) { outputStore.createPartial(EXTENSION) }
            try {
                AudioTrackMixer.mixAudioOnly(appContext, duration, tracks, partial, bitrate) { report(ExportState.Running(it)) }
                report(ExportState.Finalizing)
                // 공개한 뒤에는 취소로 되돌리지 않는다.
                withContext(NonCancellable + ioDispatcher) {
                    val published = try {
                        outputStore.publish(partial, EXTENSION)
                    } catch (error: IOException) {
                        throw FrameKitException(EditorErrorCode.OUTPUT_WRITE_FAILED, "Output could not be published", error)
                    }
                    val media = EditedMedia(outputStore.uriFor(published), MediaType.AUDIO, 0, 0, duration / 1000, MIME, published.length())
                    OutputDelivery.deliver(outputStore, listOf(media), target).single()
                }
            } finally {
                if (partial.exists()) partial.delete()
            }
        }
    }

    /** 내보낸 파일을 지운다. `FrameKitOutputs.deleteOutput` 참고. */
    public fun deleteOutput(uri: Uri): Boolean = outputStore.delete(uri)

    /** 이전 저장이 남긴 임시 파일을 지운다. */
    public fun deleteStalePartials(): Unit = outputStore.deleteStalePartials()

    private fun checkProject(project: AudioProject, sources: List<AudioSource>) {
        val byId = sources.associateBy { it.metadata.id }
        val problems = buildList {
            if (project.clips.isEmpty() || project.durationUs <= 0) add("clips")
            project.clips.forEachIndexed { index, clip ->
                val source = byId[clip.source]
                val duration = source?.metadata?.durationUs ?: Long.MAX_VALUE
                if (source == null) add("clips[$index].source")
                if (clip.sourceRange.startUs < 0 || clip.sourceRange.endExclusiveUs <= clip.sourceRange.startUs || clip.sourceRange.endExclusiveUs > duration) add("clips[$index].sourceRange")
                if (clip.timelineStartUs < 0) add("clips[$index].timelineStartUs")
                if (!clip.volume.isFinite() || clip.volume !in 0.0..AudioLoudness.MAX_VOLUME) add("clips[$index].volume")
            }
        }
        if (problems.isNotEmpty()) throw FrameKitException(EditorErrorCode.INVALID_PROJECT, problems.joinToString())
    }

    private fun SourceLocation.toUri(): Uri = when (this) {
        is SourceLocation.Content -> uri
        is SourceLocation.LocalFile -> Uri.fromFile(file)
    }

    public companion object {
        /** 음성 편집기 기본값과 같은 AAC 비트레이트(bps). */
        public const val DEFAULT_BITRATE: Int = 128_000
        private const val EXTENSION = "m4a"
        private const val MIME = "audio/mp4"
    }
}
