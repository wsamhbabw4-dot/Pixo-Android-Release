package com.pixoapp.android.ui.screens

import android.app.Application
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pixoapp.android.R
import com.pixoapp.android.data.model.MeshyRepository
import com.pixoapp.android.data.model.ModelKind
import com.pixoapp.android.data.model.ThreeDModelRepository
import com.pixoapp.android.data.video.TurntableVideoExporter
import com.pixoapp.android.data.video.VideoEditorRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ThreeDStudioState(
    val apiKey: String = "",
    val models: List<File> = emptyList(),
    val selectedModel: File? = null,
    val isGenerating: Boolean = false,
    val isExporting: Boolean = false,
    val status: String? = null,
    val error: String? = null,
    val exportedVideo: Uri? = null,
)

class ThreeDStudioViewModel(application: Application) : AndroidViewModel(application) {
    private val modelRepository = ThreeDModelRepository(application)
    private val meshyRepository = MeshyRepository(application)
    private val videoExporter = TurntableVideoExporter(
        application,
        VideoEditorRepository(application),
    )
    private val mutableState = MutableStateFlow(
        ThreeDStudioState(apiKey = meshyRepository.loadApiKey()),
    )
    val state = mutableState.asStateFlow()

    init {
        refreshModels()
    }

    fun updateApiKey(value: String) {
        mutableState.value = mutableState.value.copy(apiKey = value, error = null)
    }

    fun saveApiKey() {
        val apiKey = mutableState.value.apiKey.trim()
        if (apiKey.isBlank()) {
            mutableState.value = mutableState.value.copy(
                error = getApplication<Application>().getString(R.string.studio_key_required),
                status = null,
            )
            return
        }
        meshyRepository.saveApiKey(apiKey)
        mutableState.value = mutableState.value.copy(
            status = getApplication<Application>().getString(R.string.studio_key_saved),
            error = null,
        )
    }

    fun refreshModels() {
        viewModelScope.launch {
            try {
                val models = withContext(Dispatchers.IO) { modelRepository.listModels() }
                mutableState.value = mutableState.value.copy(models = models)
            } catch (exception: Exception) {
                reportError(exception)
            }
        }
    }

    fun selectModel(file: File) {
        try {
            val model = modelRepository.modelForGeneratedFile(file)
            mutableState.value = mutableState.value.copy(
                selectedModel = model,
                status = null,
                error = null,
                exportedVideo = null,
            )
        } catch (exception: Exception) {
            reportError(exception)
        }
    }

    fun importModel(uri: Uri) {
        viewModelScope.launch {
            try {
                mutableState.value = mutableState.value.copy(
                    status = getApplication<Application>().getString(R.string.studio_importing),
                    error = null,
                )
                val model = withContext(Dispatchers.IO) { modelRepository.importModel(uri) }
                val models = withContext(Dispatchers.IO) { modelRepository.listModels() }
                mutableState.value = mutableState.value.copy(
                    models = models,
                    selectedModel = model,
                    status = getApplication<Application>().getString(R.string.studio_imported),
                    error = null,
                )
            } catch (exception: Exception) {
                reportError(exception)
            }
        }
    }

    fun generateModel(kind: ModelKind, description: String) {
        if (mutableState.value.isGenerating) return
        viewModelScope.launch {
            mutableState.value = mutableState.value.copy(
                isGenerating = true,
                status = getApplication<Application>().getString(R.string.studio_starting),
                error = null,
                exportedVideo = null,
            )
            try {
                val model = meshyRepository.generateModel(kind, description) { status ->
                    mutableState.value = mutableState.value.copy(status = status)
                }
                val checkedModel = withContext(Dispatchers.IO) {
                    modelRepository.modelForGeneratedFile(model)
                }
                val models = withContext(Dispatchers.IO) { modelRepository.listModels() }
                mutableState.value = mutableState.value.copy(
                    models = models,
                    selectedModel = checkedModel,
                    isGenerating = false,
                    status = getApplication<Application>().getString(R.string.studio_model_complete),
                    error = null,
                )
            } catch (exception: Exception) {
                reportError(exception)
                mutableState.value = mutableState.value.copy(isGenerating = false)
            }
        }
    }

    @UnstableApi
    fun exportTurntable(view: FilamentModelTextureView?, aspectRatio: String) {
        if (mutableState.value.isExporting) return
        if (view == null) {
            mutableState.value = mutableState.value.copy(
                error = getApplication<Application>().getString(R.string.studio_wait_preview),
            )
            return
        }
        viewModelScope.launch {
            val framesDirectory = File(
                getApplication<Application>().cacheDir,
                "pixo-turntable-${System.currentTimeMillis()}",
            )
            mutableState.value = mutableState.value.copy(
                isExporting = true,
                status = getApplication<Application>().getString(R.string.studio_preparing_turntable),
                error = null,
            )
            try {
                val frames = view.captureTurntableFrames(framesDirectory)
                mutableState.value = mutableState.value.copy(status = getApplication<Application>().getString(R.string.studio_exporting_turntable))
                val videoUri = videoExporter.export(frames, aspectRatio)
                mutableState.value = mutableState.value.copy(
                    isExporting = false,
                    status = getApplication<Application>().getString(R.string.studio_turntable_saved),
                    exportedVideo = videoUri,
                    error = null,
                )
            } catch (exception: Exception) {
                reportError(exception)
                mutableState.value = mutableState.value.copy(isExporting = false)
            } finally {
                withContext(Dispatchers.IO) {
                    framesDirectory.deleteRecursively()
                }
            }
        }
    }

    fun reportError(exception: Exception) {
        mutableState.value = mutableState.value.copy(
            status = null,
            error = exception.message ?: getApplication<Application>().getString(R.string.studio_operation_error),
        )
    }
}
