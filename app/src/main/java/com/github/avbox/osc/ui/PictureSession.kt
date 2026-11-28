package com.github.avbox.osc.ui

import android.content.Context
import android.content.Intent

/** 漫画阅读器里的一章。 */
data class PictureChapter(val name: String, val url: String)

/** 打开内置漫画阅读器所需的全部上下文。 */
data class PictureSession(
    val sourceKey: String?,
    val vodId: String?,
    val title: String,
    val flag: String?,
    val chapters: List<PictureChapter>,
    val chapterIndex: Int,
    val images: List<String>,
) {

    fun toIntent(context: Context): Intent = Intent(context, PictureActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(EXTRA_SOURCE_KEY, sourceKey)
        putExtra(EXTRA_VOD_ID, vodId)
        putExtra(EXTRA_TITLE, title)
        putExtra(EXTRA_FLAG, flag)
        putExtra(EXTRA_CHAPTER_INDEX, chapterIndex)
        putStringArrayListExtra(EXTRA_CHAPTER_NAMES, ArrayList(chapters.map { it.name }))
        putStringArrayListExtra(EXTRA_CHAPTER_URLS, ArrayList(chapters.map { it.url }))
        putStringArrayListExtra(EXTRA_IMAGES, ArrayList(images))
    }

    companion object {
        private const val EXTRA_SOURCE_KEY = "picture_source_key"
        private const val EXTRA_VOD_ID = "picture_vod_id"
        private const val EXTRA_TITLE = "picture_title"
        private const val EXTRA_FLAG = "picture_flag"
        private const val EXTRA_CHAPTER_INDEX = "picture_chapter_index"
        private const val EXTRA_CHAPTER_NAMES = "picture_chapter_names"
        private const val EXTRA_CHAPTER_URLS = "picture_chapter_urls"
        private const val EXTRA_IMAGES = "picture_images"

        fun fromIntent(intent: Intent): PictureSession? {
            val names = intent.getStringArrayListExtra(EXTRA_CHAPTER_NAMES) ?: return null
            val urls = intent.getStringArrayListExtra(EXTRA_CHAPTER_URLS) ?: return null
            if (names.size != urls.size) return null
            return PictureSession(
                sourceKey = intent.getStringExtra(EXTRA_SOURCE_KEY),
                vodId = intent.getStringExtra(EXTRA_VOD_ID),
                title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
                flag = intent.getStringExtra(EXTRA_FLAG),
                chapters = names.indices.map { PictureChapter(names[it], urls[it]) },
                chapterIndex = intent.getIntExtra(EXTRA_CHAPTER_INDEX, 0),
                images = intent.getStringArrayListExtra(EXTRA_IMAGES).orEmpty(),
            )
        }
    }
}
