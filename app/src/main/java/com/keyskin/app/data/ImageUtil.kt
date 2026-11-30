package com.keyskin.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable

object ImageUtil {

    /**
     * 预览用：smooth=true 时走平滑插值，false 时最近邻（像素图不糊）。
     */
    /**
     * 预览图缓存：分组选择 / 选择按键这类弹窗每次打开都会给每一行取一张图，
     * 逐张 decodeFile 会把主线程占住（表现为按钮按下态卡着不回弹、弹窗迟迟不出来）。
     * 这里按「路径 + 采样尺寸」记最近用过的位图，第二次打开直接命中。
     */
    private val previewCache = android.util.LruCache<String, Bitmap>(32)

    fun previewDrawable(
        context: Context,
        path: String?,
        maxSize: Int,
        smooth: Boolean,
    ): BitmapDrawable? {
        val bitmap = cachedBitmap(path, maxSize) ?: return null
        return BitmapDrawable(context.resources, bitmap).apply {
            isFilterBitmap = smooth
        }
    }

    private fun cachedBitmap(path: String?, maxSize: Int): Bitmap? {
        if (path.isNullOrBlank()) return null
        val key = path + "@" + maxSize
        previewCache.get(key)?.let { return it }
        val bitmap = decodeSampled(path, maxSize) ?: return null
        previewCache.put(key, bitmap)
        return bitmap
    }

    /** 换了图 / 删了键之后把缓存清掉，免得弹窗里还显示旧图 */
    fun clearPreviewCache() {
        previewCache.evictAll()
    }

    /** 素材库预览：直接从安装包 assets 解码（这些是 22px 像素图，不需要采样） */
    fun previewDrawableFromAsset(
        context: Context,
        assetPath: String,
        smooth: Boolean,
    ): BitmapDrawable? {
        return try {
            val bitmap = context.assets.open(assetPath).use { BitmapFactory.decodeStream(it) }
                ?: return null
            BitmapDrawable(context.resources, bitmap).apply { isFilterBitmap = smooth }
        } catch (e: Throwable) {
            null
        }
    }

    /**
     * 按需采样解码，避免用户上传一张 4000px 的照片直接 OOM。
     */
    fun decodeSampled(path: String?, maxSize: Int = 1024): Bitmap? {
        if (path.isNullOrBlank()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / sample > maxSize || bounds.outHeight / sample > maxSize) {
                sample *= 2
            }
            BitmapFactory.decodeFile(
                path,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        } catch (e: Throwable) {
            null
        }
    }
}
