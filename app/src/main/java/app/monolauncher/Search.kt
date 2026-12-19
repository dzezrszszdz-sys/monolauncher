package app.monolauncher

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SearchOverlay(vm: LauncherViewModel, d: Dims) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var query by remember { mutableStateOf("") }

    val results = remember(query, vm.visibleApps) {
        val q = normalize(query.trim())
        if (q.isEmpty()) emptyList()
        else vm.visibleApps
            .filter { it.sortKey.contains(q) || normalize(it.original).contains(q) }
            .sortedBy { if (it.sortKey.startsWith(q)) 0 else 1 }
    }
    // Számológép: pl. 12*8 vagy (3+4)/2
    val calc = remember(query) { Calc.eval(query)?.let { Calc.format(it) } }

    fun open(app: AppInfo, from: Rect? = null) {
        keyboard?.hide()
        vm.searchOpen = false
        vm.open(ctx, view, app.key, from)
    }

    fun copyResult() {
        val text = calc ?: return
        clipboard.setText(AnnotatedString(text))
        Toast.makeText(ctx, "Másolva: $text", Toast.LENGTH_SHORT).show()
    }

    fun webSearch() {
        val q = query.trim()
        if (q.isEmpty()) return
        keyboard?.hide()
        vm.searchOpen = false
        val url = "https://duckduckgo.com/?q=" + Uri.encode(q)
        ctx.safeStart(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
    DisposableEffect(Unit) { onDispose { keyboard?.hide() } }

    Column(
        Modifier
            .fillMaxSize()
            .background(Ui.bg.copy(alpha = 0.98f))
            .pointerInput(Unit) { detectTapGestures { } }   // elnyeli az alatta lévő érintéseket
            .statusBarsPadding()
            .imePadding()
    ) {
        Spacer(Modifier.height(24.dp))
        BasicTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            textStyle = TextStyle(color = Ui.fg, fontSize = 30.sp, fontWeight = FontWeight.Thin),
            cursorBrush = SolidColor(Ui.fg),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                val first = results.firstOrNull()
                when {
                    first != null -> open(first)
                    calc != null -> copyResult()
                    else -> webSearch()
                }
            }),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = d.iconStart)
                .focusRequester(focus),
            decorationBox = { inner ->
                if (query.isEmpty()) {
                    Text("Keresés", color = Ui.faint, fontSize = 30.sp, fontWeight = FontWeight.Thin)
                }
                inner()
            },
        )
        Spacer(Modifier.height(20.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            if (calc != null) {
                item(key = "calc") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(d.rowH)
                            .clickable { copyResult() }
                            .padding(start = d.iconStart),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("=  $calc", color = vm.accentColor, fontSize = 26.sp, fontWeight = FontWeight.Thin)
                    }
                }
            }
            items(results, key = { it.key }) { app ->
                AppRow(
                    app = app,
                    vm = vm,
                    d = d,
                    onClick = { from -> open(app, from) },
                    onLongClick = { vm.menuApp = app },
                )
            }
            if (query.isNotBlank()) {
                item(key = "web") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(d.rowH)
                            .clickable { webSearch() }
                            .padding(start = d.iconStart, end = d.w * 0.14f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Keresés a weben: ${query.trim()}",
                            color = Ui.dim,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
