package com.measurecam

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.measurecam.databinding.ActivityPhotoPreviewBinding
import com.measurecam.util.ImageLoader
import java.util.concurrent.Executors

/** 只读预览选择器授权的单张照片。返回后继续拍摄。 */
class PhotoPreviewActivity : AppCompatActivity() {

    companion object {
        fun open(context: Context, uri: Uri) {
            context.startActivity(
                Intent(context, PhotoPreviewActivity::class.java)
                    .setData(uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }
    }

    private val reader = Executors.newSingleThreadExecutor()
    private var displayedBitmap: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityPhotoPreviewBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        binding.btnBack.setOnClickListener { finish() }

        val uri = intent.data
        val metrics = resources.displayMetrics
        val limit = maxOf(metrics.widthPixels, metrics.heightPixels).coerceIn(720, 2048)

        reader.execute {
            val image = try {
                uri?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
                    ?.let { ImageLoader.load(this, it, limit) }
            } catch (_: Exception) {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    image?.recycle()
                } else {
                    binding.loading.visibility = View.GONE
                    if (image == null) {
                        binding.message.visibility = View.VISIBLE
                        binding.btnBack.visibility = View.VISIBLE
                    } else {
                        displayedBitmap = image
                        binding.photo.setImageBitmap(image)
                    }
                }
            }
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onDestroy() {
        reader.shutdownNow()
        displayedBitmap?.recycle()
        displayedBitmap = null
        super.onDestroy()
    }
}
