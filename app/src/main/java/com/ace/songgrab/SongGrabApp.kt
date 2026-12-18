package com.ace.songgrab

import android.app.Application
import org.schabi.newpipe.extractor.NewPipe

class SongGrabApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ensureNewPipe()
    }
}

fun ensureNewPipe() {
    if (NewPipe.getDownloader() == null) {
        NewPipe.init(NetDownloader())
    }
}
