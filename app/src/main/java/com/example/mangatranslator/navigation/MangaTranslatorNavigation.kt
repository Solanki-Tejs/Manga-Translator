package com.example.mangatranslator.navigation

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.mangatranslator.core.common.AppContainer
import com.example.mangatranslator.domain.model.TranslationEngineType
import com.example.mangatranslator.engine.translation.GeminiTranslationEngine
import com.example.mangatranslator.feature.appsettings.AppSettingsScreen
import com.example.mangatranslator.feature.appsettings.AppSettingsViewModel
import com.example.mangatranslator.feature.dashboard.DashboardScreen
import com.example.mangatranslator.feature.dashboard.DashboardViewModel
import com.example.mangatranslator.feature.modelmanagement.ModelManagementScreen
import com.example.mangatranslator.feature.modelmanagement.ModelManagementViewModel
import com.example.mangatranslator.feature.ocrsettings.OcrSettingsScreen
import com.example.mangatranslator.feature.ocrsettings.OcrSettingsViewModel
import com.example.mangatranslator.feature.ocrtesting.OcrTestingScreen
import com.example.mangatranslator.feature.ocrtesting.OcrTestingViewModel
import com.example.mangatranslator.feature.translationsettings.TranslationSettingsScreen
import com.example.mangatranslator.feature.translationsettings.TranslationSettingsViewModel

object MangaTranslatorRoutes {
    const val DASHBOARD = "dashboard"
    const val OCR_SETTINGS = "ocr_settings"
    const val TRANSLATION_SETTINGS = "translation_settings"
    const val MODEL_MANAGEMENT = "model_management"
    const val OCR_TESTING = "ocr_testing"
    const val APP_SETTINGS = "app_settings"
}

@Composable
fun MangaTranslatorNavHost(
    appContainer: AppContainer,
    navController: NavHostController = rememberNavController()
) {
    NavHost(
        navController = navController,
        startDestination = MangaTranslatorRoutes.DASHBOARD
    ) {
        composable(MangaTranslatorRoutes.DASHBOARD) {
            val viewModel: DashboardViewModel = viewModel(
                factory = DashboardViewModel.factory(
                    settingsRepository = appContainer.settingsRepository,
                    modelStatusRepository = appContainer.modelStatusRepository,
                    apiKeyRepository = appContainer.apiKeyRepository
                )
            )
            DashboardScreen(
                viewModel = viewModel,
                onNavigateToOcrSettings = {
                    navController.navigate(MangaTranslatorRoutes.OCR_SETTINGS) {
                        launchSingleTop = true
                    }
                },
                onNavigateToTranslationSettings = {
                    navController.navigate(MangaTranslatorRoutes.TRANSLATION_SETTINGS) {
                        launchSingleTop = true
                    }
                },
                onNavigateToModelManagement = {
                    navController.navigate(MangaTranslatorRoutes.MODEL_MANAGEMENT) {
                        launchSingleTop = true
                    }
                },
                onNavigateToOcrTesting = {
                    navController.navigate(MangaTranslatorRoutes.OCR_TESTING) {
                        launchSingleTop = true
                    }
                },
                onNavigateToAppSettings = {
                    navController.navigate(MangaTranslatorRoutes.APP_SETTINGS) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(MangaTranslatorRoutes.OCR_SETTINGS) {
            val viewModel: OcrSettingsViewModel = viewModel(
                factory = OcrSettingsViewModel.factory(
                    settingsRepository = appContainer.settingsRepository,
                    modelStatusRepository = appContainer.modelStatusRepository
                )
            )
            OcrSettingsScreen(
                viewModel = viewModel,
                onNavigateToModelManagement = {
                    navController.navigate(MangaTranslatorRoutes.MODEL_MANAGEMENT) {
                        launchSingleTop = true
                    }
                },
                onNavigateToOcrTesting = {
                    navController.navigate(MangaTranslatorRoutes.OCR_TESTING) {
                        launchSingleTop = true
                    }
                },
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(MangaTranslatorRoutes.TRANSLATION_SETTINGS) {
            val geminiEngine = appContainer.translationEngineRegistry
                .getEngine(TranslationEngineType.ONLINE_GEMINI) as? GeminiTranslationEngine
            val viewModel: TranslationSettingsViewModel = viewModel(
                factory = TranslationSettingsViewModel.factory(
                    settingsRepository = appContainer.settingsRepository,
                    apiKeyRepository = appContainer.apiKeyRepository,
                    modelStatusRepository = appContainer.modelStatusRepository,
                    modelManager = appContainer.modelManager,
                    geminiTranslationEngine = geminiEngine
                )
            )
            TranslationSettingsScreen(
                viewModel = viewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(MangaTranslatorRoutes.MODEL_MANAGEMENT) {
            val viewModel: ModelManagementViewModel = viewModel(
                factory = ModelManagementViewModel.factory(
                    modelStatusRepository = appContainer.modelStatusRepository,
                    modelManager = appContainer.modelManager,
                    appContext = appContainer.appContext
                )
            )
            ModelManagementScreen(
                viewModel = viewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(MangaTranslatorRoutes.OCR_TESTING) {
            val viewModel: OcrTestingViewModel = viewModel(
                factory = OcrTestingViewModel.factory(
                    appContext = appContainer.appContext,
                    ocrEngineRegistry = appContainer.ocrEngineRegistry,
                    modelStatusRepository = appContainer.modelStatusRepository,
                    settingsRepository = appContainer.settingsRepository,
                    translationRepository = appContainer.translationRepository,
                    apiKeyRepository = appContainer.apiKeyRepository,
                    mangaPageProcessor = appContainer.mangaPageProcessor
                )
            )
            OcrTestingScreen(
                viewModel = viewModel,
                onNavigateToModelManagement = {
                    navController.navigate(MangaTranslatorRoutes.MODEL_MANAGEMENT) {
                        launchSingleTop = true
                    }
                },
                onNavigateToTranslationSettings = {
                    navController.navigate(MangaTranslatorRoutes.TRANSLATION_SETTINGS) {
                        launchSingleTop = true
                    }
                },
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(MangaTranslatorRoutes.APP_SETTINGS) {
            val viewModel: AppSettingsViewModel = viewModel(
                factory = AppSettingsViewModel.factory(
                    settingsRepository = appContainer.settingsRepository
                )
            )
            AppSettingsScreen(
                viewModel = viewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }
    }
}
