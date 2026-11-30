package com.naury.framekit.picker

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.naury.framekit.android.input.MediaKind
import com.naury.framekit.ui.picker.MediaPickerRequest
import com.naury.kinetica.ui.KMediaDateUnit
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PickerViewModelTest {

    private fun item(id: Long, video: Boolean = false, bucket: String = "camera", size: Long = 1_000, duration: Long = 0, mime: String? = null) = MediaItem(
        id = id,
        uri = Uri.parse("content://media/external/${if (video) "video" else "images"}/media/$id"),
        isVideo = video,
        mimeType = mime ?: if (video) "video/mp4" else "image/jpeg",
        sizeBytes = size,
        width = 4000,
        height = 3000,
        durationMs = duration,
        bucketId = bucket,
        bucketName = bucket.replaceFirstChar { it.uppercase() },
        orientation = if (video) 0 else 90,
    )

    private val library = listOf(
        item(1), item(2, video = true, duration = 5_000), item(3, bucket = "screenshots"), item(4), item(5, size = 50_000_000),
        item(6, video = true, bucket = "movies", duration = 120_000), item(7, mime = "image/gif"),
    )

    private fun viewModel(request: MediaPickerRequest, savedState: SavedStateHandle = SavedStateHandle()) =
        PickerViewModel(request, savedState, { kind, onChunk -> onChunk(library.filter { kind != MediaKind.IMAGE || !it.isVideo }) }, Dispatchers.Unconfined)
            .also { it.onAccess(Access.FULL) }

    @Test
    fun `selection keeps the order and renumbers when one is removed`() {
        val vm = viewModel(MediaPickerRequest(MediaKind.ANY, maxItems = 3))
        val items = vm.state.value.items.associateBy { it.id }
        vm.toggle(items.getValue(4))
        vm.toggle(items.getValue(1))
        vm.toggle(items.getValue(2))
        assertThat(vm.state.value.selection).containsExactly(4L, 1L, 2L).inOrder()
        // 최대 개수에 닿으면 더 고르지 않고 알린다.
        vm.toggle(items.getValue(3))
        assertThat(vm.state.value.message).isEqualTo(PickerMessage.LimitReached(3))
        assertThat(vm.state.value.selection).hasSize(3)
        // 가운데를 빼면 뒤의 번호가 당겨진다.
        vm.toggle(items.getValue(1))
        assertThat(vm.state.value.orderOf(2)).isEqualTo(2)

        vm.confirm()
        val result = vm.result.value!!
        assertThat(result.map { it.uri.lastPathSegment }).containsExactly("4", "2").inOrder()
        // 90도 돌아간 사진은 똑바로 선 크기로 돌려준다.
        assertThat(result.first().width).isEqualTo(3000)
        assertThat(result.last().durationMs).isEqualTo(5_000)
    }

    @Test
    fun `limits block large files long videos and hide other formats`() {
        val vm = viewModel(MediaPickerRequest(MediaKind.ANY, maxItems = 5, maxFileSizeBytes = 10_000_000, maxVideoDurationMs = 60_000, mimeTypes = setOf("image/jpeg", "video/*")))
        val ids = vm.state.value.items.map { it.id }
        // GIF는 형식이 맞지 않아 보이지 않는다.
        assertThat(ids).doesNotContain(7L)
        val items = vm.state.value.items.associateBy { it.id }
        vm.toggle(items.getValue(5))
        assertThat(vm.state.value.message).isEqualTo(PickerMessage.Blocked(Block.TOO_LARGE))
        vm.toggle(items.getValue(6))
        assertThat(vm.state.value.message).isEqualTo(PickerMessage.Blocked(Block.TOO_LONG))
        assertThat(vm.state.value.selection).isEmpty()
    }

    @Test
    fun `single choice finishes on tap and minimum count is enforced`() {
        val single = viewModel(MediaPickerRequest(MediaKind.IMAGE, maxItems = 1))
        assertThat(single.state.value.items.none { it.isVideo }).isTrue()
        single.toggle(single.state.value.items.first())
        assertThat(single.result.value).hasSize(1)

        val atLeastTwo = viewModel(MediaPickerRequest(MediaKind.ANY, maxItems = 4, minItems = 2))
        atLeastTwo.toggle(atLeastTwo.state.value.items.first())
        atLeastTwo.confirm()
        assertThat(atLeastTwo.result.value).isNull()
        assertThat(atLeastTwo.state.value.message).isEqualTo(PickerMessage.MinItems(2))
    }

    @Test
    fun `albums group folders and keep the selection across albums and recreation`() {
        val savedState = SavedStateHandle()
        val vm = viewModel(MediaPickerRequest(MediaKind.ANY, maxItems = 10), savedState)
        val albums = vm.state.value.albums
        assertThat(albums.first().kind).isEqualTo(AlbumKind.ALL)
        assertThat(albums.map { it.id }).contains(Album.VIDEOS_ID)
        // 폴더는 항목이 많은 순서다.
        assertThat(albums.filter { it.kind == AlbumKind.FOLDER }.map { it.name }).containsExactly("Camera", "Movies", "Screenshots").inOrder()

        vm.toggle(vm.state.value.items.first { it.id == 1L })
        vm.selectAlbum(Album.VIDEOS_ID)
        assertThat(vm.state.value.albumItems.all { it.isVideo }).isTrue()
        vm.toggle(vm.state.value.albumItems.first())

        val restored = viewModel(MediaPickerRequest(MediaKind.ANY, maxItems = 10), savedState)
        assertThat(restored.state.value.selection).containsExactly(1L, 2L).inOrder()
        assertThat(restored.state.value.albumId).isEqualTo(Album.VIDEOS_ID)
    }

    @Test
    fun `losing access stops loading and clears the list`() {
        val vm = viewModel(MediaPickerRequest(MediaKind.ANY, maxItems = 3))
        assertThat(vm.state.value.items).isNotEmpty()
        vm.onAccess(Access.NONE)
        assertThat(vm.state.value.loading).isFalse()
        assertThat(vm.state.value.items).isEmpty()
        vm.onAccess(Access.PARTIAL)
        assertThat(vm.state.value.items).isNotEmpty()
    }

    @Test
    fun `system picker results follow the limits and the minimum count`() {
        val photo = item(1).toPicked()
        val gif = item(7, mime = "image/gif").toPicked()
        val atLeastTwo = MediaPickerRequest(MediaKind.IMAGE, maxItems = 5, minItems = 2, mimeTypes = setOf("image/jpeg"))
        assertThat(filterSystemPick(atLeastTwo, listOf(photo, item(2).toPicked()))).isEqualTo(listOf(photo, item(2).toPicked()) to 0)
        // 걸러 내고 남은 것이 최소 개수보다 적으면 취소다.
        assertThat(filterSystemPick(atLeastTwo, listOf(photo, gif))).isNull()
        assertThat(filterSystemPick(atLeastTwo, listOf(photo))).isNull()
        // 모두 빠지면 빈 목록과 뺀 개수를 돌려준다.
        assertThat(filterSystemPick(atLeastTwo, listOf(gif))).isEqualTo(emptyList<Any>() to 1)
        assertThat(filterSystemPick(atLeastTwo, emptyList())).isNull()
    }

    @Test
    fun `sections follow the album and group by day and month`() {
        val vm = viewModel(MediaPickerRequest(MediaKind.ANY, maxItems = 3))
        assertThat(vm.state.value.sections.flatMap { it.items }).hasSize(vm.state.value.items.size)
        vm.selectAlbum(Album.VIDEOS_ID)
        assertThat(vm.state.value.sections.flatMap { it.items }.all { it.isVideo }).isTrue()

        val utc = java.util.TimeZone.getTimeZone("UTC")
        val now = 1_700_000_000_000L // 2023-11-14
        val day = 24L * 60 * 60
        val dated = listOf(
            item(1).copy(dateAdded = now / 1000),
            item(2).copy(dateAdded = now / 1000 - day),
            item(3).copy(dateAdded = 1_690_000_000), // 2023-07-22
            item(4).copy(dateAdded = 1_689_000_000), // 2023-07-10
            item(5),
        )
        val sections = DateGroups.of(dated, now, utc)
        assertThat(sections.map { it.key }).containsExactly(DateGroups.TODAY_KEY, DateGroups.YESTERDAY_KEY, "m-2023-7").inOrder()
        assertThat(sections.map { it.dateUnit }).containsExactly(KMediaDateUnit.Day, KMediaDateUnit.Day, KMediaDateUnit.Month).inOrder()
        // 날짜를 모르는 항목은 앞 묶음에 붙고, 맨 앞이면 머리말 없는 묶음이 된다.
        assertThat(sections.last().items.map { it.id }).containsExactly(3L, 4L, 5L).inOrder()
        val undated = DateGroups.of(listOf(item(9), item(1).copy(dateAdded = now / 1000)), now, utc)
        assertThat(undated.first().key).isEqualTo(DateGroups.UNDATED_KEY)
        assertThat(undated.first().dateMillis).isNull()
    }

    @Test
    fun `drag selection follows the limits`() {
        val vm = viewModel(MediaPickerRequest(MediaKind.ANY, maxItems = 2, maxFileSizeBytes = 10_000_000))
        val items = vm.state.value.items.associateBy { it.id }
        vm.setSelected(items.getValue(1), true)
        vm.setSelected(items.getValue(1), true)
        vm.setSelected(items.getValue(5), true)
        assertThat(vm.state.value.message).isEqualTo(PickerMessage.Blocked(Block.TOO_LARGE))
        vm.setSelected(items.getValue(2), true)
        vm.setSelected(items.getValue(3), true)
        assertThat(vm.state.value.message).isEqualTo(PickerMessage.LimitReached(2))
        assertThat(vm.state.value.selection).containsExactly(1L, 2L).inOrder()
        vm.setSelected(items.getValue(1), false)
        assertThat(vm.state.value.selection).containsExactly(2L)
    }

    @Test
    fun `request validation and mime matching`() {
        assertThat(MediaPickerRequest(MediaKind.AUDIO).validate().isValid).isFalse()
        assertThat(MediaPickerRequest(maxItems = 0).validate().isValid).isFalse()
        assertThat(MediaPickerRequest(maxItems = 3, minItems = 4).validate().isValid).isFalse()
        assertThat(MediaPickerRequest(mimeTypes = setOf("jpeg")).validate().isValid).isFalse()
        val request = MediaPickerRequest(mimeTypes = setOf("image/*", "video/mp4"))
        assertThat(request.accepts("image/heic")).isTrue()
        assertThat(request.accepts("video/mp4")).isTrue()
        assertThat(request.accepts("video/webm")).isFalse()
        assertThat(formatDuration(65_000)).isEqualTo("1:05")
        assertThat(formatDuration(3_725_000)).isEqualTo("1:02:05")
    }
}
