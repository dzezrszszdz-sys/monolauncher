package app.monolauncher

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.net.Uri
import android.os.Process
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun MenuItem(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        color = Ui.fg,
        fontSize = 15.sp,
        fontWeight = FontWeight.Normal,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
    )
}

@Composable
fun PillButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier
            .clip(shape)
            .border(1.dp, if (enabled) Ui.fg else Ui.line, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 28.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) Ui.fg else Ui.faint, fontSize = 15.sp)
    }
}

/** Sötét, lekerekített kártya. A scroll = true hosszú menükhöz való (listát ne tegyél bele). */
@Composable
fun DarkCard(scroll: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val scrollState = rememberScrollState()
    Column(
        Modifier
            .clip(Ui.shape)
            .background(Ui.card)
            .border(1.dp, Ui.line, Ui.shape)
            .then(
                if (scroll) Modifier.heightIn(max = 600.dp).verticalScroll(scrollState) else Modifier
            )
            .padding(vertical = 12.dp),
        content = content,
    )
}

private fun isSystemApp(ctx: Context, pkg: String): Boolean = try {
    val flags = ctx.packageManager.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0)).flags
    (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
} catch (e: Exception) {
    true
}

/** Az app saját gyorsműveletei (pl. „Új üzenet”). Csak alapértelmezett launcherként érhetők el. */
private fun loadShortcuts(ctx: Context, pkg: String): List<ShortcutInfo> = try {
    val la = ctx.getSystemService(LauncherApps::class.java)
    if (la == null || !la.hasShortcutHostPermission()) {
        emptyList()
    } else {
        val query = LauncherApps.ShortcutQuery()
            .setPackage(pkg)
            .setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
            )
        (la.getShortcuts(query, Process.myUserHandle()) ?: emptyList()).filter { it.isEnabled }.take(4)
    }
} catch (e: Exception) {
    emptyList()
}

private fun startShortcut(ctx: Context, sc: ShortcutInfo) {
    try {
        ctx.getSystemService(LauncherApps::class.java)?.startShortcut(sc, null, null)
    } catch (e: Exception) {
        // nem indítható – nincs teendő
    }
}

private fun uninstall(ctx: Context, pkg: String) {
    ctx.safeStart(
        Intent(Intent.ACTION_DELETE, Uri.fromParts("package", pkg, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

/** Hosszú nyomás egy alkalmazáson. */
@Composable
fun AppMenuDialog(vm: LauncherViewModel, app: AppInfo) {
    val ctx = LocalContext.current
    var shortcuts by remember(app.key) { mutableStateOf<List<ShortcutInfo>>(emptyList()) }
    LaunchedEffect(app.key) {
        shortcuts = withContext(Dispatchers.Default) { loadShortcuts(ctx, app.packageName) }
    }
    val system = remember(app.packageName) { isSystemApp(ctx, app.packageName) }

    Dialog(onDismissRequest = { vm.menuApp = null }) {
        DarkCard(scroll = true) {
            Text(
                text = app.label,
                color = Ui.fg,
                fontSize = 18.sp,
                fontWeight = FontWeight.Light,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
            )

            shortcuts.forEach { sc ->
                MenuItem("↗  ${sc.shortLabel ?: ""}") {
                    startShortcut(ctx, sc)
                    vm.menuApp = null
                }
            }

            if (vm.groups.size == 1) {
                val inGroup = vm.isInGroup(app.key, 0)
                MenuItem(if (inGroup) "Eltávolítás a kedvencekből" else "Hozzáadás a kedvencekhez") {
                    vm.toggleFavorite(app.key, 0)
                    vm.menuApp = null
                }
            } else {
                vm.groups.forEachIndexed { i, g ->
                    val inGroup = vm.isInGroup(app.key, i)
                    MenuItem((if (inGroup) "★  " else "☆  ") + g.name) {
                        vm.toggleFavorite(app.key, i)
                        vm.menuApp = null
                    }
                }
            }
            if (vm.isInGroup(app.key, vm.currentGroup)) {
                MenuItem("Feljebb") {
                    vm.moveFavoriteUp(app.key)
                    vm.menuApp = null
                }
            }

            MenuItem("Átnevezés") {
                vm.renameApp = app
                vm.menuApp = null
            }
            MenuItem(if (app.key in vm.focusApps) "Fókusz módban rejtve ✓  (visszavonás)" else "Elrejtés fókusz módban") {
                vm.toggleFocusApp(app.key)
                vm.menuApp = null
            }
            MenuItem(if (app.key in vm.delayedApps) "Várakozás megnyitás előtt ✓  (kikapcsolás)" else "Várakozás megnyitás előtt (10 mp)") {
                vm.toggleDelayed(app.key)
                vm.menuApp = null
            }
            MenuItem("Elrejtés") {
                vm.hide(app.key)
                vm.menuApp = null
            }
            MenuItem("Alkalmazás infó") {
                ctx.openAppInfo(app.packageName)
                vm.menuApp = null
            }
            if (!system) {
                MenuItem("Törlés") {
                    uninstall(ctx, app.packageName)
                    vm.menuApp = null
                }
            }
        }
    }
}

/** Alkalmazásválasztó (gesztusokhoz, elrejtettek visszahozásához). */
@Composable
fun AppPickerDialog(
    title: String,
    apps: List<AppInfo>,
    noneLabel: String?,
    onPick: (AppInfo?) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        DarkCard {
            Text(
                text = title,
                color = Ui.fg,
                fontSize = 18.sp,
                fontWeight = FontWeight.Light,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
            )
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                if (noneLabel != null) {
                    item { MenuItem(noneLabel) { onPick(null) } }
                }
                items(apps, key = { it.key }) { app ->
                    MenuItem(app.label) { onPick(app) }
                }
            }
        }
    }
}

/** Egyszerű szövegbeviteli ablak (átnevezéshez). */
@Composable
fun TextInputDialog(
    title: String,
    initial: String,
    hint: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }

    Dialog(onDismissRequest = onDismiss) {
        LaunchedEffect(Unit) { focus.requestFocus() }
        DarkCard {
            Text(
                text = title,
                color = Ui.fg,
                fontSize = 18.sp,
                fontWeight = FontWeight.Light,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
            )
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = TextStyle(color = Ui.fg, fontSize = 18.sp),
                cursorBrush = SolidColor(Ui.fg),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onConfirm(text.trim()) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp)
                    .focusRequester(focus),
                decorationBox = { inner ->
                    if (text.isEmpty()) Text(hint, color = Ui.faint, fontSize = 18.sp)
                    inner()
                },
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                Text(
                    "Mégse", color = Ui.dim, fontSize = 15.sp,
                    modifier = Modifier.clickable(onClick = onDismiss).padding(16.dp),
                )
                Text(
                    "Mentés", color = Ui.fg, fontSize = 15.sp,
                    modifier = Modifier.clickable { onConfirm(text.trim()) }.padding(16.dp),
                )
            }
        }
    }
}

/** Kedvenc csoportok kezelése (max. 4). */
@Composable
fun GroupsDialog(vm: LauncherViewModel, onDismiss: () -> Unit) {
    var editing by remember { mutableIntStateOf(-2) }   // -2 nincs, -1 új, >= 0 átnevezés

    Dialog(onDismissRequest = onDismiss) {
        DarkCard {
            Text(
                text = "Kedvenc csoportok",
                color = Ui.fg,
                fontSize = 18.sp,
                fontWeight = FontWeight.Light,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
            )
            vm.groups.forEachIndexed { i, g ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = g.name,
                        color = Ui.fg,
                        fontSize = 15.sp,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { editing = i }
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                    )
                    if (vm.groups.size > 1) {
                        Text(
                            "Törlés", color = Ui.dim, fontSize = 13.sp,
                            modifier = Modifier.clickable { vm.deleteGroup(i) }.padding(16.dp),
                        )
                    }
                }
            }
            if (vm.groups.size < 4) MenuItem("+  Új csoport") { editing = -1 }
            MenuItem("Kész", onDismiss)
        }
    }

    if (editing != -2) {
        TextInputDialog(
            title = if (editing == -1) "Új csoport" else "Csoport átnevezése",
            initial = if (editing >= 0) vm.groups.getOrNull(editing)?.name ?: "" else "",
            hint = "Név (pl. Munka)",
            onConfirm = {
                if (editing == -1) vm.addGroup(it) else vm.renameGroup(editing, it)
                editing = -2
            },
            onDismiss = { editing = -2 },
        )
    }
}

/** Késleltetett megnyitás: 10 másodperc várakozás, hogy ne a megszokás nyissa meg az appot. */
@Composable
fun DelayOverlay(vm: LauncherViewModel, p: PendingOpen) {
    val ctx = LocalContext.current
    val view = LocalView.current
    var left by remember(p) { mutableIntStateOf(10) }

    LaunchedEffect(p) {
        while (left > 0) {
            delay(1000)
            left--
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.97f))
            .pointerInput(Unit) { detectTapGestures { } }
            .statusBarsPadding()
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Biztosan megnyitod?", color = Ui.fg, fontSize = 22.sp, fontWeight = FontWeight.Light)
        Spacer(Modifier.height(8.dp))
        Text(p.label, color = Ui.dim, fontSize = 15.sp)
        Spacer(Modifier.height(24.dp))
        Text(
            text = if (left > 0) left.toString() else "·",
            color = Ui.fg,
            fontSize = 96.sp,
            fontWeight = FontWeight.Thin,
        )
        Spacer(Modifier.height(32.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PillButton("Mégsem") { vm.pending = null }
            PillButton("Megnyitás", enabled = left == 0) {
                vm.pending = null
                vm.openNow(ctx, view, p.key, p.from)
            }
        }
    }
}
