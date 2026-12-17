package ru.pavlig43.rootnocombro.api.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import ru.pavlig43.rootnocombro.api.component.RootNocombroComponent
import ru.pavlig43.theme.NocombroTheme

@Composable
fun App(
    rootNocombroComponent: RootNocombroComponent,
    update: UpdateStatus? = null,
    onUpdate: () -> Unit = {},
) {
    val darkMode by rootNocombroComponent.settingsComponent.darkMode.collectAsState()

    NocombroTheme(darkTheme = darkMode) {
        Column(Modifier.fillMaxSize()) {
            if (update != null) UpdateBanner(update, onUpdate)
            RootNocombroScreen(rootNocombroComponent)
        }
    }
}

sealed interface UpdateStatus {
    data object Available : UpdateStatus
    data class Downloading(val percent: Int) : UpdateStatus
    data object Installing : UpdateStatus
    data object Failed : UpdateStatus
}

@Composable
private fun UpdateBanner(status: UpdateStatus, onUpdate: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(color = if (status == UpdateStatus.Failed) colors.errorContainer else colors.surfaceContainerHigh) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (status) {
                UpdateStatus.Available -> {
                    Box(Modifier.size(10.dp).background(Color(0xFF28A745), CircleShape))
                    Text("Доступно обновление")
                    TextButton(onClick = onUpdate) { Text("Обновить") }
                }
                is UpdateStatus.Downloading -> Text("Загрузка обновления… ${status.percent}%")
                UpdateStatus.Installing -> Text("Установка обновления…")
                UpdateStatus.Failed -> {
                    Text("Не удалось обновить приложение")
                    TextButton(onClick = onUpdate) { Text("Повторить") }
                }
            }
        }
    }
}
