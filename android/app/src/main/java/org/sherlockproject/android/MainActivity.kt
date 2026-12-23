package org.sherlockproject.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.sherlockproject.android.ui.InvestigationScreen
import org.sherlockproject.android.ui.InvestigationViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val viewModel: InvestigationViewModel = viewModel()
            val darkTheme = viewModel.darkTheme.collectAsStateWithLifecycle().value
            SherlockTheme(darkTheme) {
                InvestigationScreen(viewModel)
            }
        }
    }
}

@Composable
private fun SherlockTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) darkColorScheme() else lightColorScheme(),
        content = content
    )
}
