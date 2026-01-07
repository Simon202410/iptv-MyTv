package top.yogiczy.mytv.ui.screens.leanback.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.TvLazyListState
import androidx.tv.foundation.lazy.list.itemsIndexed
import top.yogiczy.mytv.ui.utils.handleLeanbackKeyEvents
import kotlin.math.max

@Composable
fun LeanbackSourceSwitchDialog(
    modifier: Modifier = Modifier,
    showDialogProvider: () -> Boolean = { false },
    onDismissRequest: () -> Unit = {},
    sourceUrlsProvider: () -> List<String> = { emptyList() },
    currentSourceUrlProvider: () -> String = { "" },
    onSourceSelected: (String) -> Unit = {},
) {
    val sourceUrls = sourceUrlsProvider()
    val currentSourceUrl = currentSourceUrlProvider()

    if (showDialogProvider() && sourceUrls.isNotEmpty()) {
        AlertDialog(
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = modifier.width(800.dp),
            onDismissRequest = onDismissRequest,
            confirmButton = { Text(text = "按确认键选择直播源") },
            title = {
                Column {
                    Text("切换直播源")
                    Text(
                        text = "共 ${sourceUrls.size} 个可用源",
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            },
            text = {
                var hasFocused by remember { mutableStateOf(false) }
                val currentIndex = sourceUrls.indexOf(currentSourceUrl).let { if (it < 0) 0 else it }

                TvLazyColumn(
                    state = TvLazyListState(max(0, currentIndex)),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(sourceUrls) { index, sourceUrl ->
                        val focusRequester = remember { FocusRequester() }
                        var isFocused by remember { mutableStateOf(false) }

                        LaunchedEffect(Unit) {
                            if (sourceUrl == currentSourceUrl && !hasFocused) {
                                hasFocused = true
                                focusRequester.requestFocus()
                            }
                        }

                        androidx.tv.material3.ListItem(
                            modifier = Modifier
                                .focusRequester(focusRequester)
                                .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
                                .handleLeanbackKeyEvents(
                                    onSelect = {
                                        if (isFocused) onSourceSelected(sourceUrl)
                                        else focusRequester.requestFocus()
                                    },
                                ),
                            selected = currentSourceUrl == sourceUrl,
                            onClick = { },
                            headlineContent = {
                                androidx.tv.material3.Text(
                                    text = formatSourceUrl(sourceUrl, index),
                                    modifier = Modifier.fillMaxWidth(),
                                    maxLines = if (isFocused) Int.MAX_VALUE else 2,
                                )
                            },
                            supportingContent = {
                                if (currentSourceUrl == sourceUrl) {
                                    androidx.tv.material3.Text(
                                        text = "当前使用",
                                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                                    )
                                }
                            },
                            trailingContent = {
                                if (currentSourceUrl == sourceUrl) {
                                    androidx.tv.material3.Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = "checked",
                                    )
                                }
                            },
                        )
                    }
                }
            },
        )
    }
}

/**
 * 格式化源URL显示
 */
private fun formatSourceUrl(url: String, index: Int): String {
    return "源 ${index + 1}: ${formatUrlForDisplay(url)}"
}

/**
 * 简化URL用于显示
 */
private fun formatUrlForDisplay(url: String): String {
    return when {
        url.length <= 60 -> url
        url.startsWith("http://") || url.startsWith("https://") -> {
            val domain = url.substringAfter("://").substringBefore("/")
            val path = url.substringAfter(domain).let {
                if (it.length > 30) "...${it.takeLast(30)}" else it
            }
            "$domain$path"
        }
        else -> "${url.take(30)}...${url.takeLast(30)}"
    }
}
