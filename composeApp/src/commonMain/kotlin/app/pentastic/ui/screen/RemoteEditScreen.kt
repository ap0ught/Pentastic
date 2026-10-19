package app.pentastic.ui.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pentastic.remote.RemoteEditService
import app.pentastic.remote.generateQrMatrix
import app.pentastic.ui.theme.AppTheme
import app.pentastic.ui.theme.AppTheme.colors
import app.pentastic.ui.theme.captionBarHeight
import org.koin.compose.koinInject

@Composable
fun RemoteEditScreen(
    onNavigateBack: () -> Unit = {},
) {
    val service = koinInject<RemoteEditService>()
    val url by service.url.collectAsState()
    val running by service.isRunning.collectAsState()

    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (!running) service.start()
    }

    val matrix = remember(url) { if (url.isNotBlank()) generateQrMatrix(url) else null }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AppTheme.colors.background)
            .padding(top = captionBarHeight())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onNavigateBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = colors.pageTitle)
            }
            Text(
                text = "Remote edit",
                style = TextStyle(color = colors.pageTitle, fontSize = 28.sp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Scan this QR code with your phone to view and edit your tasks.",
            color = colors.primaryText,
        )
        Spacer(Modifier.height(16.dp))
        if (matrix != null) {
            Canvas(modifier = Modifier.size(256.dp)) {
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
        } else {
            Text("Starting server…", color = colors.hint)
        }
        Spacer(Modifier.height(16.dp))
        Text(text = url, color = colors.hint, fontSize = 12.sp)
    }
}
