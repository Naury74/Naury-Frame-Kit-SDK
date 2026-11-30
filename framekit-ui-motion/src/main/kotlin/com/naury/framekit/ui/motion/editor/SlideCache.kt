package com.naury.framekit.ui.motion.editor

import android.graphics.Bitmap
import android.util.LruCache
import com.naury.framekit.core.model.SourceId
import com.naury.framekit.motion.source.MotionSourceLoader
import java.util.concurrent.ConcurrentHashMap

/**
 * 사진을 긴 변 [longEdge](px)로 풀어 몇 장만 기억해 둔다. 밀려난 비트맵은 그리는 중일 수 있어 recycle하지 않고 GC에 맡긴다.
 *
 * 사진마다 따로 잠가, 다음 사진을 미리 푸는 동안에도 지금 사진은 기다리지 않고 꺼낸다.
 */
internal class SlideCache(private val loader: MotionSourceLoader, private val longEdge: Int, capacity: Int) {

    // LruCache는 스스로 스레드 안전하다.
    private val cache = object : LruCache<String, Bitmap>(capacity) {}
    private val locks = ConcurrentHashMap<String, Any>()
    private val decoding = ConcurrentHashMap.newKeySet<String>()

    fun get(id: String): Bitmap {
        cache.get(id)?.let { return it }
        synchronized(locks.getOrPut(id) { Any() }) {
            cache.get(id)?.let { return it }
            decoding += id
            try {
                return loader.decodeStill(SourceId(id), longEdge).also { cache.put(id, it) }
            } finally {
                decoding -= id
            }
        }
    }

    /** 이미 풀었거나 푸는 중인지. 미리 풀기를 겹쳐 시작하지 않을 때 쓴다. */
    fun contains(id: String): Boolean = cache.get(id) != null || id in decoding

    fun clear() = cache.evictAll()
}
