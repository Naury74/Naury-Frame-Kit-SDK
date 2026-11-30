package com.naury.framekit.android.project

import android.os.Parcelable
import androidx.core.net.toUri
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.input.isSingleSource
import com.naury.framekit.android.session.ImageProjectSnapshot
import com.naury.framekit.android.session.SourceFingerprint
import com.naury.framekit.android.session.SourceReference
import com.naury.framekit.android.session.VideoProjectSnapshot
import com.naury.framekit.core.model.MediaType
import com.naury.framekit.core.validation.ValidationCode
import com.naury.framekit.core.validation.ValidationIssue
import kotlinx.parcelize.IgnoredOnParcel
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * 다시 편집할 수 있게 저장해 두는 편집 내용. 결과([com.naury.framekit.android.result.FrameKitResult.Success.project])로 받아
 * [value]를 보관했다가, [fromValue]로 되살려 같은 원본과 함께 요청의 `project`로 넘기면 같은 편집 상태로 열린다.
 *
 * 원본 픽셀은 담지 않고 원본 참조(호스트가 넘긴 Uri·파일 경로)와 확인용 정보(형식·크기·방향, 영상은 길이)만 담는다. 다시 열 때
 * 원본이 없으면 `SOURCE_UNAVAILABLE`, 다른 이미지·영상이면 `INVALID_SOURCE`, 편집 값이 지금 원본·설정에 맞지 않으면
 * `INVALID_PROJECT`로 편집기가 실패를 보인다.
 *
 * 형식에는 버전이 있고 모르는 값은 무시하므로, 이후 판의 SDK도 이 값을 읽는다. 더 새 판이 만든 값 중 이 판이 읽을 수 없는 것은
 * [fromValue]가 거부한다. Android와 iOS의 값은 서로 바꿔 쓸 수 없다.
 *
 * @property value 보관할 문자열(JSON). 내용은 바뀔 수 있으므로 직접 해석하지 않는다.
 */
@Parcelize
public class EditedProject private constructor(public val value: String) : Parcelable {

    @IgnoredOnParcel
    private val file: EditedProjectFile = decode(value)

    /** [MediaType.IMAGE](사진 편집기) 또는 [MediaType.VIDEO](영상 편집기). */
    public val mediaType: MediaType get() = if (file.video != null) MediaType.VIDEO else MediaType.IMAGE

    /** 편집에 쓴 원본 수. 요청의 `input`은 이 수만큼의 원본이어야 한다. */
    public val sourceCount: Int get() = file.sources.size

    /** 처음 편집할 때 넘긴 원본. 원본을 옮기지 않았다면 그대로 요청의 `input`으로 쓴다. */
    public val input: EditorInput
        get() {
            val inputs = file.sources.map { it.toInput() }
            return inputs.singleOrNull() ?: EditorInput.Multiple(inputs)
        }

    /** 사진 편집기의 쪽별 편집. FrameKit 내부용이다. */
    public val imagePages: List<EditedImagePage>? get() = file.images

    /** 영상 편집기의 편집. FrameKit 내부용이다. */
    public val video: EditedVideo? get() = file.video

    /** 원본 순서대로의 확인용 정보. FrameKit 내부용이다. */
    public val fingerprints: List<SourceFingerprint> get() = file.fingerprints

    /**
     * [editor] 편집기에서 [input]과 함께 열 수 있는지 확인한다. 요청의 `validate()`가 부른다. FrameKit 내부용이다.
     *
     * @return 종류가 다르거나, [input]이 `UriSource`·`FileSource`(또는 그것만 담은 `Multiple`)가 아니거나, 원본 수가
     *   [sourceCount]와 다르면 문제 목록.
     */
    public fun issuesFor(input: EditorInput, editor: MediaType): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        if (mediaType != editor) issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "project", "The project belongs to another editor")
        val items = (input as? EditorInput.Multiple)?.items ?: listOf(input)
        if (items.any { !it.isSingleSource } || items.size != sourceCount) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "project", "Input must be the $sourceCount Uri or file sources of the project")
        }
        return issues
    }

    override fun equals(other: Any?): Boolean = other is EditedProject && other.value == value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "EditedProject(${mediaType.name}, sources=$sourceCount)"

    public companion object {
        /** 이 판이 쓰는 형식 버전. */
        public const val FORMAT_VERSION: Int = 1

        /**
         * [value]의 최대 길이(글자). 결과 Intent의 크기 한도 안에 들도록 정했다. 넘으면(그리기가 아주 많은 경우 등) 결과의
         * `project`는 `null`이다.
         */
        public const val MAX_VALUE_LENGTH: Int = 200_000

        private const val FORMAT = "framekit.project"

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /**
         * 보관해 둔 [value]를 되살린다.
         *
         * @throws IllegalArgumentException FrameKit 편집 내용이 아니거나, 손상됐거나, 이 판이 읽을 수 없는 더 새 형식일 때.
         */
        public fun fromValue(value: String): EditedProject = EditedProject(value)

        /** 사진 편집기의 결과. 쪽은 결과 순서다. 너무 크면 `null`. FrameKit 내부용이다. */
        public fun ofImages(pages: List<EditedImagePage>): EditedProject? {
            require(pages.isNotEmpty()) { "At least one page is needed" }
            return encode(EditedProjectFile(sources = pages.map { it.source }, fingerprints = pages.map { it.fingerprint }, images = pages))
        }

        /**
         * 영상 편집기의 결과. 너무 크면 `null`. FrameKit 내부용이다.
         *
         * @param sources 영상 원본. 0번은 [VideoProjectSnapshot]의 0번 원본이고, 나머지는 [VideoProjectSnapshot.extraSources] 순서다.
         */
        public fun ofVideo(sources: List<SourceReference>, fingerprints: List<SourceFingerprint>, project: VideoProjectSnapshot): EditedProject? {
            require(sources.isNotEmpty() && sources.size == fingerprints.size) { "Every source needs a fingerprint" }
            return encode(EditedProjectFile(sources = sources, fingerprints = fingerprints, video = EditedVideo(project)))
        }

        private fun encode(file: EditedProjectFile): EditedProject? =
            json.encodeToString(EditedProjectFile.serializer(), file).takeIf { it.length <= MAX_VALUE_LENGTH }?.let(::EditedProject)

        private fun decode(value: String): EditedProjectFile {
            val file = try {
                json.decodeFromString(EditedProjectFile.serializer(), value)
            } catch (error: SerializationException) {
                throw IllegalArgumentException("Not a FrameKit project", error)
            }
            require(file.format == FORMAT) { "Not a FrameKit project" }
            require(file.minReaderVersion <= FORMAT_VERSION) { "Project needs a newer FrameKit" }
            require(file.sources.isNotEmpty() && file.sources.size == file.fingerprints.size) { "Project sources are damaged" }
            require((file.images == null) != (file.video == null)) { "Project has no edits" }
            require(file.images == null || file.images.size == file.sources.size) { "Project pages are damaged" }
            return file
        }

        private fun SourceReference.toInput(): EditorInput = when (this) {
            is SourceReference.Content -> EditorInput.UriSource(uri.toUri())
            is SourceReference.LocalFile -> EditorInput.FileSource(absolutePath)
        }
    }
}

/** 사진 한 장의 편집. 배경 제거 마스크는 담지 않는다. */
@Serializable
public data class EditedImagePage(val source: SourceReference, val fingerprint: SourceFingerprint, val project: ImageProjectSnapshot)

/** 영상 편집. 원본은 [EditedProject.input] 순서다. */
@Serializable
public data class EditedVideo(val project: VideoProjectSnapshot)

// version은 쓴 판, minReaderVersion은 읽을 수 있는 가장 낮은 판이다. 뜻이 바뀌는 변경만 minReaderVersion을 올린다.
@Serializable
internal data class EditedProjectFile(
    val format: String = "framekit.project",
    val version: Int = EditedProject.FORMAT_VERSION,
    val minReaderVersion: Int = 1,
    val sources: List<SourceReference>,
    val fingerprints: List<SourceFingerprint>,
    val images: List<EditedImagePage>? = null,
    val video: EditedVideo? = null,
)
