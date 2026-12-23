// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project

package com.muse.feature.settings.rsi

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RsiSuggestionsViewModel @Inject constructor(
    private val service: RsiSuggestionService,
) : ViewModel() {

    data class UiState(
        val loading: Boolean = false,
        val suggestions: List<RsiSuggestion> = emptyList(),
        val error: String? = null,
        val message: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            service.listSuggestions()
                .onSuccess { list ->
                    _state.update { it.copy(loading = false, suggestions = list, error = null) }
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(loading = false, error = e.message ?: "加载 RSI 建议失败")
                    }
                }
        }
    }

    fun accept(id: String) {
        viewModelScope.launch {
            service.accept(id)
                .onSuccess {
                    _state.update { it.copy(message = "✓ 已接受建议 $id") }
                    refresh()
                }
                .onFailure { e ->
                    _state.update { it.copy(error = e.message ?: "接受建议失败") }
                }
        }
    }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }
}
