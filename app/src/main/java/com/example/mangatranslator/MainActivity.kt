package com.example.mangatranslator

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.mangatranslator.navigation.MangaTranslatorNavHost
import com.example.mangatranslator.ui.theme.MangaTranslatorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appContainer = (application as MangaTranslatorApplication).appContainer
        setContent {
            MangaTranslatorTheme {
                MangaTranslatorNavHost(appContainer = appContainer)
            }
        }
    }
}