package top.yogiczy.mytv.ui.screens.leanback.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retry
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import top.yogiczy.mytv.data.entities.EpgList
import top.yogiczy.mytv.data.entities.IptvGroupList
import top.yogiczy.mytv.data.entities.IptvGroupList.Companion.iptvList
import top.yogiczy.mytv.data.repositories.epg.EpgRepository
import top.yogiczy.mytv.data.repositories.iptv.IptvRepository
import top.yogiczy.mytv.data.utils.Constants
import top.yogiczy.mytv.ui.utils.SP

class LeanbackMainViewModel : ViewModel() {
    private val iptvRepository = IptvRepository()
    private val epgRepository = EpgRepository()

    private val _uiState = MutableStateFlow<LeanbackMainUiState>(LeanbackMainUiState.Loading())
    val uiState: StateFlow<LeanbackMainUiState> = _uiState.asStateFlow()

    // 当前配置的直播源URL（可能是单个源或源列表）
    private val _configuredSourceUrl = MutableStateFlow(SP.iptvSourceUrl)
    val configuredSourceUrl: StateFlow<String> = _configuredSourceUrl.asStateFlow()

    // 当前配置的源URL对应的所有源列表
    private val _availableSourceUrls = MutableStateFlow<List<String>>(emptyList())
    val availableSourceUrls: StateFlow<List<String>> = _availableSourceUrls.asStateFlow()

    // 当前正在使用的源URL（从源列表中选择的某一个）
    private val _currentSourceUrl = MutableStateFlow(SP.iptvSourceUrl)
    val currentSourceUrl: StateFlow<String> = _currentSourceUrl.asStateFlow()

    init {
        viewModelScope.launch {
            refreshAvailableSourceUrls()
            refreshIptv()
            refreshEpg()
        }
    }

    /**
     * 刷新可用的源列表
     */
    private suspend fun refreshAvailableSourceUrls() {
        _configuredSourceUrl.value = SP.iptvSourceUrl
        _availableSourceUrls.value = iptvRepository.getSourceUrlList(SP.iptvSourceUrl)

        // 如果当前使用的源不在列表中，使用第一个
        if (_currentSourceUrl.value !in _availableSourceUrls.value && _availableSourceUrls.value.isNotEmpty()) {
            _currentSourceUrl.value = _availableSourceUrls.value.first()
        }
    }

    /**
     * 切换到指定的源URL
     */
    fun switchToSourceUrl(sourceUrl: String) {
        if (sourceUrl !in _availableSourceUrls.value) return

        viewModelScope.launch {
            _currentSourceUrl.value = sourceUrl
            refreshIptvFromCurrentSource()
            refreshEpg()
        }
    }

    /**
     * 从当前选择的源刷新频道列表
     */
    private suspend fun refreshIptvFromCurrentSource() {
        flow {
            emit(
                iptvRepository.getIptvGroupList(
                    sourceUrl = _currentSourceUrl.value,
                    cacheTime = 0, // 切换源时不使用缓存，强制刷新
                    simplify = SP.iptvSourceSimplify,
                )
            )
        }
            .retryWhen { _, attempt ->
                if (attempt >= Constants.HTTP_RETRY_COUNT) return@retryWhen false

                _uiState.value =
                    LeanbackMainUiState.Loading("获取远程直播源(${attempt + 1}/${Constants.HTTP_RETRY_COUNT})...")
                delay(Constants.HTTP_RETRY_INTERVAL)
                true
            }
            .catch {
                _uiState.value = LeanbackMainUiState.Error(it.message)
            }
            .map {
                _uiState.value = LeanbackMainUiState.Ready(iptvGroupList = it)
                it
            }
            .collect()
    }

    private suspend fun refreshIptv() {
        flow {
            emit(
                iptvRepository.getIptvGroupList(
                    sourceUrl = SP.iptvSourceUrl,
                    cacheTime = SP.iptvSourceCacheTime,
                    simplify = SP.iptvSourceSimplify,
                )
            )
        }
            .retryWhen { _, attempt ->
                if (attempt >= Constants.HTTP_RETRY_COUNT) return@retryWhen false

                _uiState.value =
                    LeanbackMainUiState.Loading("获取远程直播源(${attempt + 1}/${Constants.HTTP_RETRY_COUNT})...")
                delay(Constants.HTTP_RETRY_INTERVAL)
                true
            }
            .catch {
                _uiState.value = LeanbackMainUiState.Error(it.message)
                SP.iptvSourceUrlHistoryList -= SP.iptvSourceUrl
            }
            .map {
                _uiState.value = LeanbackMainUiState.Ready(iptvGroupList = it)
                SP.iptvSourceUrlHistoryList += SP.iptvSourceUrl
                it
            }
            .collect()
    }

    private suspend fun refreshEpg() {
        if (_uiState.value is LeanbackMainUiState.Ready) {
            val iptvGroupList = (_uiState.value as LeanbackMainUiState.Ready).iptvGroupList

            flow {
                emit(
                    epgRepository.getEpgList(
                        xmlUrl = SP.epgXmlUrl,
                        filteredChannels = iptvGroupList.iptvList.map { it.channelName },
                        refreshTimeThreshold = SP.epgRefreshTimeThreshold,
                    )
                )
            }
                .retry(Constants.HTTP_RETRY_COUNT) { delay(Constants.HTTP_RETRY_INTERVAL); true }
                .catch {
                    emit(EpgList())
                    SP.epgXmlUrlHistoryList -= SP.epgXmlUrl
                }
                .map { epgList ->
                    _uiState.value =
                        (_uiState.value as LeanbackMainUiState.Ready).copy(epgList = epgList)
                    SP.epgXmlUrlHistoryList += SP.epgXmlUrl
                }
                .collect()
        }
    }
}

sealed interface LeanbackMainUiState {
    data class Loading(val message: String? = null) : LeanbackMainUiState
    data class Error(val message: String? = null) : LeanbackMainUiState
    data class Ready(
        val iptvGroupList: IptvGroupList = IptvGroupList(),
        val epgList: EpgList = EpgList(),
    ) : LeanbackMainUiState
}