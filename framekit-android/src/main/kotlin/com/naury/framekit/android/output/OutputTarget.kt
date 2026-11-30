package com.naury.framekit.android.output

import android.os.Parcelable
import com.naury.framekit.core.validation.ValidationCode
import com.naury.framekit.core.validation.ValidationIssue
import com.naury.framekit.core.validation.ValidationResult
import kotlinx.parcelize.Parcelize
import java.io.File

/** export 파일의 저장 위치. */
public sealed interface OutputTarget : Parcelable {

    /** 범위를 벗어난 이름·경로가 있으면 [ValidationResult.Invalid]. 편집기는 `INVALID_CONFIGURATION`을 돌려준다. */
    public fun validate(): ValidationResult = ValidationResult.Valid

    /**
     * 호스트 앱의 `files/framekit/exports/`에 저장되는 최종 파일로, SDK의 FileProvider가 제공하는
     * `content://` Uri로 반환된다.
     *
     * 파일의 소유권은 호스트에 있다. SDK는 성공한 결과를 스스로 삭제하지 않으므로, 더 이상 필요 없으면
     * [FrameKitOutputs.deleteOutput]을 호출하거나 파일을 옮긴다.
     */
    @Parcelize
    public data object AppFile : OutputTarget

    /**
     * 기기 갤러리(MediaStore)에 저장하고 MediaStore `content://` Uri를 반환한다. 사진·GIF는 `Pictures/`, 영상은 `Movies/`,
     * 소리는 `Music/`, PDF는 `Download/` 아래에 [albumName] 폴더로 들어간다.
     *
     * API 29 이상은 권한이 필요 없다. API 28 이하는 호스트가 `WRITE_EXTERNAL_STORAGE`를 선언하고 사용자가 허용해야 한다.
     * 선언하지 않았으면 `INVALID_CONFIGURATION`, 허용하지 않았으면 `PERMISSION_DENIED`다. 저장한 항목은 사용자의 갤러리에
     * 남으며 [FrameKitOutputs.deleteOutput]으로 지우지 않는다.
     *
     * @property albumName 폴더 이름, 1..64자. 경로 구분자(`/`, `\`)와 `: * ? " < > |`는 쓸 수 없고 `.`으로 시작할 수 없다.
     *   `null`이면 각 폴더 바로 아래에 저장한다.
     * @property fileNamePattern 확장자를 뺀 파일 이름. [FILE_NAME_TOKENS] 참고.
     */
    @Parcelize
    public data class Gallery(
        val albumName: String? = null,
        val fileNamePattern: String = DEFAULT_FILE_NAME_PATTERN,
    ) : OutputTarget {
        override fun validate(): ValidationResult {
            val issues = mutableListOf<ValidationIssue>()
            if (albumName != null && !isValidName(albumName, MAX_ALBUM_NAME_LENGTH)) {
                issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "output.albumName", "Use 1..$MAX_ALBUM_NAME_LENGTH characters without path separators")
            }
            checkPattern(fileNamePattern, issues)
            return ValidationResult.of(issues)
        }
    }

    /**
     * 호스트가 쓸 수 있는 폴더(앱 내부·외부 전용 폴더 등)에 저장하고 `file://` Uri를 반환한다. 폴더가 없으면 만든다.
     * 다른 앱과 공유하려면 호스트의 FileProvider로 바꿔 넘긴다. 파일은 호스트가 관리한다.
     *
     * @property absolutePath 폴더의 절대 경로. 상대 경로면 `INVALID_CONFIGURATION`, 만들거나 쓸 수 없으면 저장할 때
     *   `OUTPUT_WRITE_FAILED`다.
     * @property fileNamePattern 확장자를 뺀 파일 이름. [FILE_NAME_TOKENS] 참고. 같은 이름이 있으면 `_1`, `_2`를 붙인다.
     */
    @Parcelize
    public data class Directory(
        val absolutePath: String,
        val fileNamePattern: String = DEFAULT_FILE_NAME_PATTERN,
    ) : OutputTarget {
        override fun validate(): ValidationResult {
            val issues = mutableListOf<ValidationIssue>()
            if (!File(absolutePath).isAbsolute) issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "output.absolutePath", "Must be an absolute path")
            checkPattern(fileNamePattern, issues)
            return ValidationResult.of(issues)
        }
    }

    public companion object {
        /** 기본 파일 이름. 예: `FrameKit_20261130_141500`. */
        public const val DEFAULT_FILE_NAME_PATTERN: String = "FrameKit_{date}_{time}"

        /**
         * 파일 이름에 쓸 수 있는 자리 표시: `{date}`(저장한 날, `yyyyMMdd`), `{time}`(저장한 시각, `HHmmss`, 기기 시간대).
         * 그 밖의 `{`·`}`는 쓸 수 없다. 이름은 1..[MAX_FILE_NAME_LENGTH]자이고, 경로 구분자와 `: * ? " < > |`는 쓸 수 없으며
         * `.`으로 시작할 수 없다. 확장자는 형식에 맞게 붙는다.
         */
        public val FILE_NAME_TOKENS: Set<String> = setOf("{date}", "{time}")

        public const val MAX_FILE_NAME_LENGTH: Int = 100
        public const val MAX_ALBUM_NAME_LENGTH: Int = 64

        private val FORBIDDEN = Regex("[/\\\\:*?\"<>|\\p{Cntrl}]")

        internal fun isValidName(name: String, maxLength: Int): Boolean =
            name.isNotBlank() && name.length <= maxLength && !name.startsWith(".") && !FORBIDDEN.containsMatchIn(name) && name.trim() == name

        private fun checkPattern(pattern: String, issues: MutableList<ValidationIssue>) {
            val plain = FILE_NAME_TOKENS.fold(pattern) { text, token -> text.replace(token, "0") }
            if (!isValidName(pattern, MAX_FILE_NAME_LENGTH) || '{' in plain || '}' in plain) {
                issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "output.fileNamePattern", "Use 1..$MAX_FILE_NAME_LENGTH characters, {date} and {time} only")
            }
        }
    }
}
