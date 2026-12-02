package com.sally.gallery

import android.app.Application
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.video.VideoFrameDecoder

class SallyGalleryApp : Application(), ImageLoaderFactory {

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                // GIF animasi: pakai ImageDecoder di Android 9+, fallback GifDecoder di bawahnya
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
                // Thumbnail frame dari video
                add(VideoFrameDecoder.Factory())
            }
            .crossfade(true)
            .build()
}
