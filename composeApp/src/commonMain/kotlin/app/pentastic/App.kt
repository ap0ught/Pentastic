package app.pentastic

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import app.pentastic.data.DataStoreRepository
import app.pentastic.data.ThemeMode
import app.pentastic.nav.SetupNavGraph
import app.pentastic.remote.RemoteEditService
import app.pentastic.remote.generateQrMatrix
import app.pentastic.ui.theme.AppTheme
import org.jetbrains.compose.ui.tooling.preview.Preview
import org.koin.compose.koinInject
import org.koin.mp.KoinPlatform

@Composable
@Preview
fun App() {
    // Check if Koin has been initialized before attempting to inject DataStoreRepository.
    // In Android Studio Compose Preview mode, Koin's Application context is not started,
    // which previously caused an IllegalStateException when calling koinInject().
    val dataStoreRepository = if (KoinPlatform.getKoinOrNull() != null) {
        koinInject<DataStoreRepository>()
    } else {
        null
    }

    val remoteEditService = if (KoinPlatform.getKoinOrNull() != null) {
        koinInject<RemoteEditService>()
    } else {
        null
    }

    // Default to DAY_NIGHT theme if dataStoreRepository is null (e.g., during Preview rendering)
    val themeOrdinal by dataStoreRepository?.themeMode?.collectAsState(initial = ThemeMode.DAY_NIGHT.ordinal)
        ?: remember { mutableStateOf(ThemeMode.DAY_NIGHT.ordinal) }
    val themeMode = ThemeMode.fromOrdinal(themeOrdinal)

    val url by remoteEditService?.url?.collectAsState() ?: remember { mutableStateOf("") }
    LaunchedEffect(remoteEditService) {
        remoteEditService?.start()
    }

    val matrix = remember(url) { if (url.isNotBlank()) generateQrMatrix(url, 128) else null }

    AppTheme(themeMode = themeMode) {
        val navController = rememberNavController()
        Box(Modifier.fillMaxSize()) {
            SetupNavGraph(navController = navController)
            if (matrix != null) {
                Canvas(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 144.dp, end = 144.dp)
                        .size(72.dp)
                        .background(Color.White)
                ) {
                    val cell = size.minDimension / matrix.size
                    matrix.forEachIndexed { y, row ->
                        row.forEachIndexed { x, c ->
                            if (c == '1') {
                                drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell, cell))
                            } else {
                                drawRect(Color.White, Offset(x * cell, y * cell), Size(cell, cell))
                            }
                        }
                    }
                }
            }
        }
    }
}
