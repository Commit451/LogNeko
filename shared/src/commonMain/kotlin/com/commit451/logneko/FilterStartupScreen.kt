package com.commit451.logneko

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Keep capture gated until filters load; unreadable data must not become defaults. */
@Composable
fun FilterStartupScreen(finishing: Boolean, error: String?, onRetry: () -> Unit) {
    LogcatTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (error == null || finishing) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text(if (finishing) "Finishing filter saves…" else "Loading saved filters…")
                } else {
                    Text(error, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 640.dp))
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onRetry, modifier = Modifier.testTag("retry-filter-load")) { Text("Retry") }
                }
            }
        }
    }
}
