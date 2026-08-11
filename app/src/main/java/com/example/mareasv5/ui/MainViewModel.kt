package com.example.mareasv5.ui

import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mareasv5.data.AppData
import com.example.mareasv5.data.Repository
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

sealed interface UiState {
    data object Gps : UiState
    data object Loading : UiState
    data class Ready(val data: AppData) : UiState
    data class Error(val text: String) : UiState
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = Repository()
    private val gps = LocationServices.getFusedLocationProviderClient(application)
    private val _state = MutableStateFlow<UiState>(UiState.Gps)
    val state: StateFlow<UiState> = _state

    fun refresh() = viewModelScope.launch {
        val granted = ContextCompat.checkSelfPermission(
            getApplication(), android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            _state.value = UiState.Error("Permiso GPS no concedido")
            return@launch
        }
        _state.value = UiState.Gps
        try {
            val request = CurrentLocationRequest.Builder()
                .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                .setDurationMillis(25_000)
                .setMaxUpdateAgeMillis(0)
                .build()
            val location = gps.getCurrentLocation(request, CancellationTokenSource().token).await()
                ?: error("GPS no disponible")
            _state.value = UiState.Loading
            _state.value = UiState.Ready(repository.load(location.latitude, location.longitude))
        } catch (error: Exception) {
            _state.value = UiState.Error(error.message ?: "Error al cargar datos")
        }
    }
}
