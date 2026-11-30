package com.naury.framekit.core.audio

import com.google.common.truth.Truth.assertThat
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.core.video.AudioClip
import com.naury.framekit.core.video.AudioRole
import com.naury.framekit.core.video.TimeRangeUs
import org.junit.Test

class AudioPolishTest {

    private var next = 0
    private val ids: () -> String = { "n${next++}" }

    // 20ms 칸. [loud] 구간(초)만 amplitude, 나머지는 noise.
    private fun levels(seconds: Double, amplitude: Float, noise: Float = 0.001f, loud: List<ClosedFloatingPointRange<Double>> = listOf(0.0..seconds)): AudioLevels {
        val count = (seconds * 50).toInt()
        return AudioLevels(FloatArray(count) { i -> val t = i / 50.0; if (loud.any { t >= it.start && t < it.endInclusive }) amplitude else noise }, 20_000)
    }

    private fun voice(id: String, lengthUs: Long, start: Long = 0) = AudioClip(id, SourceId(id), TimeRangeUs(0, lengthUs), timelineStartUs = start, role = AudioRole.VOICE)

    @Test
    fun `quiet clip is raised to the target`() {
        // -26 dBFS 정도의 고른 소리는 -14 dBFS까지 +12 dB(약 4배)지만 최대 2배로 막힌다.
        val quiet = AudioLoudness.match(voice("a", 2_000_000), levels(2.0, 0.05f), 2_000_000)!!
        assertThat(quiet.volume).isEqualTo(2.0)
        // -20 dBFS → +6 dB.
        val mid = AudioLoudness.match(voice("a", 2_000_000), levels(2.0, 0.1f), 2_000_000)!!
        assertThat(mid.volume).isWithin(0.01).of(AudioLoudness.toLinear(6.0))
        assertThat(mid.limitedByPeak).isFalse()
    }

    @Test
    fun `loud clip is lowered and peaks never pass the ceiling`() {
        val loud = AudioLoudness.match(voice("a", 2_000_000), levels(2.0, 0.9f), 2_000_000)!!
        assertThat(loud.volume).isLessThan(1.0)
        assertThat(loud.volume * 0.9).isAtMost(AudioLoudness.toLinear(AudioLoudness.PEAK_CEILING_DB) + 0.005)
        // 대부분 조용하고 한 번 크게 튀면, 크기는 키우고 싶어도 봉우리에서 막힌다.
        val spiky = AudioLevels(FloatArray(100) { if (it == 50) 0.8f else 0.05f }, 20_000)
        val match = AudioLoudness.match(voice("a", 2_000_000), spiky, 2_000_000)!!
        assertThat(match.limitedByPeak).isTrue()
        assertThat(match.volume * 0.8).isAtMost(AudioLoudness.toLinear(AudioLoudness.PEAK_CEILING_DB) + 0.005)
    }

    @Test
    fun `pauses do not count and silent clips cannot be matched`() {
        val withPauses = levels(4.0, 0.1f, loud = listOf(0.0..1.0, 3.0..4.0))
        val steady = levels(4.0, 0.1f)
        val a = AudioLoudness.match(voice("a", 4_000_000), withPauses, 4_000_000)!!
        val b = AudioLoudness.match(voice("a", 4_000_000), steady, 4_000_000)!!
        assertThat(a.volume).isEqualTo(b.volume)
        assertThat(AudioLoudness.match(voice("a", 4_000_000), levels(4.0, 0.0005f), 4_000_000)).isNull()
    }

    @Test
    fun `only the audible source range is measured`() {
        // 원본 앞 1초는 크고 뒤는 작다. 뒤만 쓰면 작은 쪽 기준으로 키운다.
        val source = levels(4.0, 0.5f, noise = 0.05f, loud = listOf(0.0..1.0))
        val tail = AudioClip("a", SourceId("a"), TimeRangeUs(1_000_000, 4_000_000), timelineStartUs = 0, role = AudioRole.VOICE)
        assertThat(AudioLoudness.match(tail, source, 3_000_000)!!.volume).isEqualTo(2.0)
    }

    @Test
    fun `long silences are shortened keeping margins`() {
        // 0~1초 말, 1~3초 조용, 3~4초 말, 4~4.4초 짧은 쉼, 4.4~5초 말.
        val source = levels(5.0, 0.3f, loud = listOf(0.0..1.0, 3.0..4.0, 4.4..5.0))
        val project = AudioProject(listOf(voice("a", 5_000_000)))
        val silences = SilenceTrimming.findSilences(project, { source })!!
        assertThat(silences).containsExactly(TimeRangeUs(1_000_000 + SilenceTrimming.MARGIN_US, 3_000_000 - SilenceTrimming.MARGIN_US))
        val trimmed = SilenceTrimming.removeSilences(project, silences, ids)
        assertThat(trimmed.durationUs).isEqualTo(5_000_000 - SilenceTrimming.removedUs(silences))
        assertThat(trimmed.mainClips).hasSize(2)
    }

    @Test
    fun `silence is relative to each clip and music under it blocks trimming`() {
        // 작게 녹음한 말(0.02)의 쉬는 부분(0.0005)도 찾는다.
        val soft = levels(3.0, 0.02f, noise = 0.0005f, loud = listOf(0.0..1.0, 2.0..3.0))
        val project = AudioProject(listOf(voice("a", 3_000_000)))
        assertThat(SilenceTrimming.findSilences(project, { soft })).hasSize(1)
        // 같은 자리에 음악이 들리면 지우지 않는다.
        val music = AudioClip("m", SourceId("m"), TimeRangeUs(0, 3_000_000), timelineStartUs = 0, role = AudioRole.MUSIC)
        val withMusic = AudioProject(listOf(voice("a", 3_000_000), music))
        val musicLevels = levels(3.0, 0.2f)
        assertThat(SilenceTrimming.findSilences(withMusic, { if (it.value == "m") musicLevels else soft })).isEmpty()
        // 크기를 모르는 조각이 있으면 판단하지 않는다.
        assertThat(SilenceTrimming.findSilences(withMusic, { if (it.value == "m") null else soft })).isNull()
    }

    @Test
    fun `unread tail of a waveform is kept`() {
        // 파형이 앞 1초만 있으면(시간 제한 등) 읽은 1초 안에서만 찾고 뒤 4초는 지우지 않는다.
        val partial = levels(1.0, 0.0005f)
        assertThat(SilenceTrimming.findSilences(AudioProject(listOf(voice("a", 5_000_000))), { partial }))
            .containsExactly(TimeRangeUs(SilenceTrimming.MARGIN_US, 1_000_000 - SilenceTrimming.MARGIN_US))
    }

    @Test
    fun `silences across two clips map to output time`() {
        // 두 번째 조각은 원본 1초부터 쓴다(첫 0.5초 조용 → 결과 2~2.5초... 앞 조각 끝 조용과 이어진다).
        val a = levels(2.0, 0.3f, loud = listOf(0.0..1.5))
        val b = levels(3.0, 0.3f, loud = listOf(1.5..3.0))
        val second = AudioClip("b", SourceId("b"), TimeRangeUs(1_000_000, 3_000_000), timelineStartUs = 2_000_000, role = AudioRole.VOICE)
        val project = AudioProject(listOf(voice("a", 2_000_000), second))
        val silences = SilenceTrimming.findSilences(project, { if (it.value == "a") a else b })!!
        assertThat(silences).containsExactly(TimeRangeUs(1_500_000 + SilenceTrimming.MARGIN_US, 2_500_000 - SilenceTrimming.MARGIN_US))
    }

    @Test
    fun `ducking lowers music around voice with fades`() {
        val voiceClip = voice("v", 2_000_000, start = 3_000_000)
        val ranges = AudioDucking.duckRanges(listOf(voiceClip, AudioClip("m", SourceId("m"), TimeRangeUs(0, 10_000_000), 0)), 10_000_000)
        assertThat(ranges).containsExactly(TimeRangeUs(3_000_000 - AudioDucking.FADE_US, 5_000_000 + AudioDucking.FADE_US))
        assertThat(AudioDucking.gainAt(1_000_000, ranges)).isEqualTo(1.0)
        assertThat(AudioDucking.gainAt(4_000_000, ranges)).isWithin(1e-9).of(AudioDucking.reducedGain)
        assertThat(AudioDucking.gainAt(3_000_000 - AudioDucking.FADE_US / 2, ranges)).isWithin(1e-9).of((1 + AudioDucking.reducedGain) / 2)
        assertThat(AudioDucking.gainAt(5_000_000 + AudioDucking.FADE_US, ranges)).isEqualTo(1.0)
        assertThat(AudioDucking.gainPoints(ranges).map { it.first }).containsExactly(2_700_000L, 3_000_000L, 5_000_000L, 5_300_000L).inOrder()
    }

    @Test
    fun `close voices stay ducked and muted voice is ignored`() {
        val ranges = AudioDucking.duckRanges(listOf(voice("a", 1_000_000), voice("b", 1_000_000, start = 1_400_000), voice("c", 1_000_000, start = 5_000_000).copy(volume = 0.0)), 10_000_000)
        assertThat(ranges).hasSize(1)
        assertThat(AudioDucking.gainAt(1_200_000, ranges)).isWithin(1e-9).of(AudioDucking.reducedGain)
    }
}
