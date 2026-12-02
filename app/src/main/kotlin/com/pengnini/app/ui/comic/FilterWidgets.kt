package com.pengnini.app.ui.comic

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pengnini.app.Container
import com.pengnini.app.R
import com.pengnini.app.data.online.ComicFilters
import com.pengnini.app.data.online.Suggestion
import com.pengnini.app.ui.theme.Radius
import com.pengnini.app.ui.theme.Space
import com.pengnini.app.ui.theme.TextSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 누르기·길게 누르기가 되는 작은 칩(기본 칩은 길게 누르기를 받지 못한다). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilterPill(
    text: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    selected: Boolean = false,
    struck: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(Radius.small)
    Surface(
        shape = shape,
        color = if (selected) colors.primary.copy(alpha = 0.22f) else colors.surfaceVariant,
        contentColor = if (struck) colors.onSurfaceVariant else if (selected) colors.primary else colors.onSurface,
        modifier = Modifier.clip(shape).combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Text(
            text,
            fontSize = TextSize.support,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textDecoration = if (struck) TextDecoration.LineThrough else null,
            modifier = Modifier.padding(horizontal = Space.md, vertical = Space.sm),
        )
    }
}

/** 자동완성 후보 목록. */
@Composable
fun SuggestionList(items: List<Suggestion>, onPick: (Suggestion) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier) {
        items(items, key = { it.tag.key }) { s ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(s) }
                    .padding(horizontal = Space.lg, vertical = Space.md),
            ) {
                Text(s.tag.key, fontSize = TextSize.body, modifier = Modifier.weight(1f))
                if (s.count > 0) {
                    Text("%,d".format(s.count), fontSize = TextSize.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 설정의 '숨긴 필터': 입력(자동완성) + 목록 + 해제. */
@Composable
fun HiddenFiltersDialog(onDismiss: () -> Unit) {
    val prefs = Container.prefs
    val scope = rememberCoroutineScope()
    val hidden by prefs.hiddenFilters.collectAsStateWithLifecycle(initialValue = emptyList())
    var input by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<Suggestion>>(emptyList()) }
    LaunchedEffect(input) {
        delay(250)
        ComicFilters.suggest(input).collect { suggestions = it }
    }
    fun add(raw: String) {
        scope.launch { prefs.setHiddenFilter(ComicFilters.normalize(raw), true) }
        input = ""
        suggestions = emptyList()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hidden_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text(stringResource(R.string.hidden_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (input.isNotBlank()) add(input) }),
                    trailingIcon = {
                        IconButton(enabled = input.isNotBlank(), onClick = { add(input) }) {
                            Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.hidden_add))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (input.isNotBlank()) {
                    SuggestionList(suggestions, onPick = { add(it.tag.key) }, modifier = Modifier.heightIn(max = 260.dp))
                } else if (hidden.isEmpty()) {
                    Text(
                        stringResource(R.string.hidden_empty),
                        fontSize = TextSize.support,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Space.md),
                    )
                } else {
                    LazyColumn(Modifier.heightIn(max = 260.dp)) {
                        items(hidden, key = { it }) { f ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(f, fontSize = TextSize.body, modifier = Modifier.weight(1f))
                                IconButton(onClick = { scope.launch { prefs.setHiddenFilter(f, false) } }) {
                                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.hidden_remove))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.folder_dialog_close)) } },
    )
}
