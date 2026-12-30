// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ime.fork

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.UiThread
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import splitties.dimensions.dp
import java.io.File

/**
 * 「最近」混排页（对齐语燕）：最近发送的自定义表情在前、最近 emoji/符号在后，
 * 都可点发。
 */
@SuppressLint("ViewConstructor")
class RecentMixedView(
    context: Context,
    private val onStickerClick: (File) -> Unit,
    private val onTextClick: (String) -> Unit,
) : FrameLayout(context) {

    sealed interface Item {
        data class Sticker(val file: File) : Item
        data class Text(val text: String) : Item
    }

    private val recycler = RecyclerView(context)
    private val adapter = MixedAdapter()
    private val emptyHint = TextView(context).apply {
        text = "还没有最近记录"
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(0xFF333333.toInt())
        visibility = GONE
    }

    init {
        recycler.layoutManager = GridLayoutManager(context, 6)
        recycler.adapter = adapter
        recycler.setPadding(dp(8), dp(8), dp(8), dp(8))
        recycler.clipToPadding = false
        addView(recycler, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(
            emptyHint,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            },
        )
    }

    fun refresh(recentTexts: List<String>) {
        val stickers = StickerStore.recentFiles(context).map { Item.Sticker(it) }
        adapter.items = stickers + recentTexts.map { Item.Text(it) }
        adapter.notifyDataSetChanged()
        emptyHint.visibility = if (adapter.items.isEmpty()) VISIBLE else GONE
    }

    private inner class MixedAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var items: List<Item> = emptyList()

        override fun getItemCount(): Int = items.size

        override fun getItemViewType(position: Int): Int = if (items[position] is Item.Sticker) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val cellSize = dp(56)
            val cell: android.view.View = if (viewType == 1) {
                ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        cellSize,
                    )
                }
            } else {
                TextView(context).apply {
                    textSize = 24f
                    gravity = Gravity.CENTER
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        cellSize,
                    )
                }
            }
            return object : RecyclerView.ViewHolder(cell) {}
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val item = items[position]) {
                is Item.Sticker -> {
                    val image = holder.itemView as ImageView
                    loadThumb(image, item.file)
                    image.setOnClickListener { onStickerClick(item.file) }
                }

                is Item.Text -> {
                    val tv = holder.itemView as TextView
                    tv.text = item.text
                    tv.setOnClickListener { onTextClick(item.text) }
                }
            }
        }

        @UiThread
        private fun loadThumb(image: ImageView, file: File) {
            image.tag = file.absolutePath
            val target = dp(140)
            Thread {
                try {
                    if (file.extension.lowercase() == "gif" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, _, _ ->
                            decoder.setTargetSize(target, target)
                        }
                        image.post {
                            if (image.tag == file.absolutePath) {
                                image.setImageDrawable(drawable)
                                (drawable as? AnimatedImageDrawable)?.start()
                            }
                        }
                        return@Thread
                    }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= target &&
                        bounds.outHeight / (sample * 2) >= target
                    ) {
                        sample *= 2
                    }
                    val bmp = BitmapFactory.decodeFile(
                        file.absolutePath,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                    image.post {
                        if (image.tag == file.absolutePath) {
                            if (bmp != null) image.setImageBitmap(bmp) else image.setImageDrawable(null)
                        }
                    }
                } catch (e: Exception) {
                    image.post {
                        if (image.tag == file.absolutePath) image.setImageDrawable(null)
                    }
                }
            }.start()
        }
    }
}
