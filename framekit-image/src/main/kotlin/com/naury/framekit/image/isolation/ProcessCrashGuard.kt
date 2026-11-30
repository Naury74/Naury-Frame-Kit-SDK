package com.naury.framekit.image.isolation

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit
import java.util.concurrent.ConcurrentHashMap

/**
 * 분리 프로세스에서 돌던 기능이 이 기기에서 프로세스를 죽인 적이 있는지 기억한다. 기능마다 [feature] 이름으로 따로 둔다.
 *
 * 메모리가 부족해 시스템이 프로세스를 끝낸 경우와 구별하려고, 실제 작업 중에 연달아 [CRASHES_TO_BLOCK]번 죽어야 막는다
 * ([recordCrash]). 앱이나 OS가 업데이트되면(모델·드라이버가 바뀌었을 수 있으므로) 기록을 무시하고 다시 시도하게 한다.
 */
public class ProcessCrashGuard(context: Context, private val feature: String) {

    private val appContext = context.applicationContext

    /** 이 빌드(앱 버전 + OS 빌드)에서 [feature]가 프로세스를 죽인 적이 있으면 `true`. */
    public val isBlocked: Boolean
        get() = cache.getOrPut(feature) { prefs().getString(feature, null) == buildKey() }

    /** 지금 빌드에서 [feature]를 쓰지 않도록 기록한다. */
    public fun block() {
        prefs().edit { putString(feature, buildKey()) }
        cache[feature] = true
    }

    /**
     * 실제 작업 중에 프로세스가 죽었음을 기록한다. 지금 빌드에서 연달아 [CRASHES_TO_BLOCK]번째면 [block]하고 `true`를
     * 돌려준다. `false`면 다시 시도해도 된다. 모델 확인·내려받기처럼 작업이 아닌 호출의 끊김은 기록하지 않는다.
     */
    public fun recordCrash(): Boolean {
        val key = buildKey()
        val saved = prefs().getString(crashKey, null)
        val previous = if (saved?.substringBeforeLast(SEPARATOR) == key) saved.substringAfterLast(SEPARATOR).toIntOrNull() ?: 0 else 0
        val count = previous + 1
        if (count >= CRASHES_TO_BLOCK) {
            prefs().edit { remove(crashKey) }
            block()
            return true
        }
        prefs().edit { putString(crashKey, "$key$SEPARATOR$count") }
        return false
    }

    /** 작업이 끝까지 돌았다. 연달아 죽은 횟수를 지운다. */
    public fun recordSuccess() {
        if (prefs().contains(crashKey)) prefs().edit { remove(crashKey) }
    }

    private val crashKey get() = "$feature$CRASH_SUFFIX"

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun buildKey(): String {
        val version = try {
            val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        } catch (_: PackageManager.NameNotFoundException) {
            0L
        }
        return "$version|${Build.FINGERPRINT}"
    }

    public companion object {
        /** 막기 전에 연달아 죽어야 하는 횟수. */
        public const val CRASHES_TO_BLOCK: Int = 2

        private const val PREFS = "framekit_isolation"
        private const val CRASH_SUFFIX = ".crashes"
        private const val SEPARATOR = '#'
        private val cache = ConcurrentHashMap<String, Boolean>()
    }
}
