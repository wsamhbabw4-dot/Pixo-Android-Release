package com.pixoapp.android.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.key
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import com.pixoapp.android.R
import com.pixoapp.android.data.model.ModelKind

@Composable
@UnstableApi
fun ThreeDStudioScreen(
    onBack: () -> Unit,
    viewModel: ThreeDStudioViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsState()
    var selectedKind by remember { mutableStateOf(ModelKind.PLACE) }
    var prompt by remember { mutableStateOf("") }
    var aspectRatio by remember { mutableStateOf("9:16") }
    var previewView by remember(state.selectedModel?.absolutePath) {
        mutableStateOf<FilamentModelTextureView?>(null)
    }
    val modelPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importModel(uri)
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.studio_back)) }
            Text(
                text = stringResource(R.string.studio_3d_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(stringResource(R.string.studio_3d_intro), style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            value = state.apiKey,
            onValueChange = viewModel::updateApiKey,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.studio_meshy_key)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
        )
        Button(onClick = viewModel::saveApiKey) {
            Text(stringResource(R.string.studio_save_key))
        }
        Text(stringResource(R.string.studio_meshy_note), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.studio_model_type), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ModelKind.entries.forEach { kind ->
                FilterChip(
                    selected = selectedKind == kind,
                    onClick = { selectedKind = kind },
                    label = { Text(stringResource(kind.labelRes)) },
                )
            }
        }
        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.studio_model_prompt)) },
            minLines = 3,
            maxLines = 6,
        )
        Button(
            onClick = { viewModel.generateModel(selectedKind, prompt) },
            enabled = !state.isGenerating && state.apiKey.isNotBlank(),
        ) {
            Text(if (state.isGenerating) stringResource(R.string.studio_generating) else stringResource(R.string.studio_generate))
        }
        Button(onClick = { modelPicker.launch(arrayOf("*/*")) }) {
            Text(stringResource(R.string.studio_import_glb))
        }
        if (state.isGenerating || state.isExporting) CircularProgressIndicator()
        state.status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.models.isNotEmpty()) {
            Text(stringResource(R.string.studio_library), style = MaterialTheme.typography.titleMedium)
            state.models.forEach { model ->
                TextButton(onClick = { viewModel.selectModel(model) }) {
                    Text(if (model == state.selectedModel) "● ${model.name}" else model.name)
                }
            }
        }
        val selectedModel = state.selectedModel
        if (selectedModel != null) {
            Text(stringResource(R.string.studio_preview), style = MaterialTheme.typography.titleMedium)
            key(selectedModel.absolutePath) {
                AndroidView(
                    factory = { context ->
                        FilamentModelTextureView(context, selectedModel).also { modelView ->
                            modelView.onLoadError = { message ->
                                viewModel.reportError(IllegalStateException(message))
                            }
                            previewView = modelView
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(360.dp),
                )
            }
            Text(stringResource(R.string.studio_drag))
            Text(stringResource(R.string.studio_video_ratio))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("9:16", "16:9").forEach { ratio ->
                    FilterChip(
                        selected = aspectRatio == ratio,
                        onClick = { aspectRatio = ratio },
                        label = { Text(ratio) },
                    )
                }
            }
            Button(
                onClick = { viewModel.exportTurntable(previewView, aspectRatio) },
                enabled = !state.isExporting && !state.isGenerating,
            ) {
                Text(stringResource(R.string.studio_export))
            }
            if (state.exportedVideo != null) Text(stringResource(R.string.studio_saved))
        } else {
            Text(stringResource(R.string.studio_empty))
        }
    }
}
