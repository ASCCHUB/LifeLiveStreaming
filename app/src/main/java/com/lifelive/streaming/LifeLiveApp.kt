package com.lifelive.streaming

import android.app.Application
import com.lifelive.streaming.director.DirectorEngine

class LifeLiveApp : Application() {
    /** Created on first use (when the user opens Director mode). */
    val engine: DirectorEngine by lazy { DirectorEngine(this) }
}
