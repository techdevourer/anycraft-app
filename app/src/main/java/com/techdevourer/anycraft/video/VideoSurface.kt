package com.techdevourer.anycraft.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlin.concurrent.thread

/** Decodes and draws the craft's pictures on its own thread, so buttons and sliders stay smooth. */
class VideoSurface(context: Context, private val feed: VideoFeed) : SurfaceView(context), SurfaceHolder.Callback {

    private var worker: Worker? = null

    init {
        holder.addCallback(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        worker = Worker(holder).also { it.start() }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        worker?.redraw = true
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // The surface must not be drawn on after this returns.
        worker?.finish()
        worker = null
    }

    private inner class Worker(private val holder: SurfaceHolder) {
        @Volatile var redraw = true
        @Volatile private var running = true

        /** Two bitmaps in turn: one may still be on its way to the screen while the other is filled. */
        private val pool = arrayOfNulls<Bitmap>(2)
        private var turn = 0
        private var shown: Bitmap? = null
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val target = RectF()
        private lateinit var thread: Thread

        fun start() {
            thread = thread(name = "video") { loop() }
        }

        fun finish() {
            running = false
            thread.join()
        }

        private fun loop() {
            while (running) {
                val picture = feed.take(WAIT_MS)?.let(::decode)
                if (picture != null) shown = picture
                if (picture != null || redraw) {
                    redraw = false
                    draw()
                }
            }
        }

        private fun decode(jpeg: ByteArray): Bitmap? {
            turn = (turn + 1) % pool.size
            val options = BitmapFactory.Options().apply {
                inMutable = true
                inBitmap = pool[turn]
            }
            val bitmap = try {
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
            } catch (_: IllegalArgumentException) {
                // The picture size changed, so the old bitmap does not fit any more.
                options.inBitmap = null
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
            }
            if (bitmap != null) pool[turn] = bitmap
            return bitmap
        }

        private fun draw() {
            val canvas = holder.lockHardwareCanvas() ?: return
            try {
                canvas.drawColor(Color.BLACK)
                val picture = shown ?: return
                val scale = minOf(canvas.width / picture.width.toFloat(), canvas.height / picture.height.toFloat())
                val width = picture.width * scale
                val height = picture.height * scale
                val left = (canvas.width - width) / 2
                val top = (canvas.height - height) / 2
                target.set(left, top, left + width, top + height)
                canvas.drawBitmap(picture, null, target, paint)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }
    }

    private companion object {
        const val WAIT_MS = 100L
    }
}
