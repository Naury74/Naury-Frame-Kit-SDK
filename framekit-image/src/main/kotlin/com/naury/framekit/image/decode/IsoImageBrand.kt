package com.naury.framekit.image.decode

import android.os.Build
import java.io.InputStream

/**
 * ISO BMFF(`ftyp` 상자)로 시작하는 HEIF·AVIF 파일의 종류.
 *
 * 기기에 디코더가 없으면 BitmapFactory가 크기조차 읽지 못해 손상된 파일과 구분되지 않으므로, 내용 앞부분으로 먼저 판단한다.
 *
 * @property mimeType 결과와 원본 정보에 쓰는 형식.
 * @property minSdk 플랫폼 디코더가 이 형식을 읽는 최소 API.
 * @property isSequence 움직이는 이미지(이미지 시퀀스)면 `true`. 편집기는 정지 이미지만 연다.
 */
internal enum class IsoImageBrand(val mimeType: String, val minSdk: Int, val isSequence: Boolean) {
    HEIC("image/heic", Build.VERSION_CODES.P, false),
    HEIF("image/heif", Build.VERSION_CODES.P, false),
    HEIF_SEQUENCE("image/heif-sequence", Build.VERSION_CODES.P, true),
    AVIF("image/avif", Build.VERSION_CODES.S, false),
    AVIF_SEQUENCE("image/avif-sequence", Build.VERSION_CODES.S, true),
    ;

    /** 이 기기의 플랫폼 디코더가 읽을 수 있으면 `true`. */
    val isDecodable: Boolean get() = !isSequence && Build.VERSION.SDK_INT >= minSdk

    companion object {
        // ftyp 상자는 크기·이름(8바이트), 주 brand·버전(8바이트), 호환 brand(4바이트씩) 순서다.
        private const val MAX_FTYP = 256

        /** [stream]이 HEIF·AVIF로 시작하면 그 종류, 아니면 `null`. 스트림은 닫지 않는다. */
        fun read(stream: InputStream): IsoImageBrand? {
            val head = ByteArray(MAX_FTYP)
            var read = 0
            while (read < head.size) {
                val count = stream.read(head, read, head.size - read)
                if (count < 0) break
                read += count
            }
            if (read < 16 || String(head, 4, 4, Charsets.US_ASCII) != "ftyp") return null
            val size = ((head[0].toInt() and 0xFF) shl 24) or ((head[1].toInt() and 0xFF) shl 16) or
                ((head[2].toInt() and 0xFF) shl 8) or (head[3].toInt() and 0xFF)
            val end = minOf(if (size in 16..MAX_FTYP) size else read, read)
            val major = String(head, 8, 4, Charsets.US_ASCII)
            val compatible = (16..end - 4 step 4).map { String(head, it, 4, Charsets.US_ASCII) }
            return classify(major, compatible.toSet())
        }

        private fun classify(major: String, compatible: Set<String>): IsoImageBrand? {
            val brands = compatible + major
            // 주 brand가 시퀀스면 움직이는 이미지다. 정지 이미지에 시퀀스가 함께 들어 있으면 정지 이미지를 연다.
            return when {
                major == "avis" -> AVIF_SEQUENCE
                major in HEIF_SEQUENCE_BRANDS -> HEIF_SEQUENCE
                "avif" in brands -> AVIF
                brands.any { it in HEIC_BRANDS } -> HEIC
                "mif1" in brands -> HEIF
                "avis" in brands -> AVIF_SEQUENCE
                brands.any { it in HEIF_SEQUENCE_BRANDS } -> HEIF_SEQUENCE
                else -> null
            }
        }

        private val HEIC_BRANDS = setOf("heic", "heix", "heim", "heis")
        private val HEIF_SEQUENCE_BRANDS = setOf("msf1", "hevc", "hevx", "hevm", "hevs")
    }
}
