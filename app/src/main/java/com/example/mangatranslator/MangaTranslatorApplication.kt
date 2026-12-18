package com.example.mangatranslator

import android.app.Application
import com.example.mangatranslator.core.common.AppContainer

class MangaTranslatorApplication : Application() {
    lateinit var appContainer: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        appContainer = AppContainer(this)
    }
}
