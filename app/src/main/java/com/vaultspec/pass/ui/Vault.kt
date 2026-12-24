package com.vaultspec.pass.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.OneTimeCode
import com.vaultspec.pass.data.OrgInvite
import com.vaultspec.pass.data.Orgs
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.Reported
import kotlin.math.asin
import kotlin.math.sqrt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** [icon] is for the tablet rail and sidebar, [line] for the phone bar. */
private enum class Tab(val label: String, val icon: ImageVector, val line: ImageVector) {
    VAULT("Vault", Icons.Rounded.Home, Icons.Outlined.Home),
    SHARED("Shared", Icons.Rounded.People, Icons.Outlined.People), HEALTH("Health", Icons.Rounded.Favorite, Icons.Outlined.FavoriteBorder),
    GENERATOR("Generator", Icons.Rounded.Password, Icons.Outlined.Password), SETTINGS("Settings", Icons.Rounded.Person, Icons.Outlined.Person)
}

/** The bar and rail. The generator opens from +, and one-time codes from the list's chips. */
private val NavTabs = Tab.entries - Tab.GENERATOR

/** A category in the list: everything, live one-time codes, favourites, or one item type. */
private sealed interface Filter {
    data object All : Filter
    data object Codes : Filter
    data object Favorites : Filter
    data class OfType(val type: ItemType) : Filter
}

/** The kinds of item there are, apart from one-time codes, which [Filter.Codes] shows together with those kept in logins. */
private fun listedTypes(items: List<Item>) = ItemType.entries.filter { t -> t != ItemType.ONE_TIME_CODE && items.any { it.payload.type == t } }

private val Item.hasCode get() = payload.oneTimeCodes.isNotEmpty()

private enum class Layout { COMPACT, MEDIUM, EXPANDED }

private val ItemType.plural get() = when (this) {
    ItemType.IDENTITY -> "Identities"
    ItemType.WIFI -> "Wi-Fi Networks"
    else -> "${label}s"
}

/**
 * Everything shown while unlocked. Phones get a fixed bottom bar with "+" raised in its centre; tablets a vertical
 * pill with list and detail side by side; large screens a sidebar with categories.
 */
@Composable
fun VaultHome(store: PassStore) {
    val allItems by store.items.collectAsState()
    val selectedVault by store.selectedVault.collectAsState()
    val items = if (selectedVault == null) allItems else allItems.filter { it.vaultId == selectedVault }
    var managingVaults by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(Tab.VAULT) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Pair<Item?, ItemType>?>(null) }
    // A scanned, pasted or opened otpauth:// link for a new One-Time Code item
    var codeLink by remember { mutableStateOf<String?>(null) }
    // A generated password or username for a new login
    var prefill by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var scanSheet by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<String?>(null) }
    val scanner = rememberCodeScanner(onResult = { codeLink = it; editing = null to ItemType.ONE_TIME_CODE }, onError = { scanError = it })
    val pendingLink by store.pendingCodeSetup.collectAsState()
    LaunchedEffect(pendingLink) {
        val link = pendingLink ?: return@LaunchedEffect
        store.pendingCodeSetup.value = null
        val problem = OneTimeCode.problem(link)
        if (problem != null) scanError = problem else { codeLink = link; editing = null to ItemType.ONE_TIME_CODE }
    }
    var creating by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf<Filter>(Filter.All) }
    var search by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    // The guided look around: once per account on this phone, and again from Settings
    val context = LocalContext.current
    val targets = remember { TourTargets() }
    var touring by rememberSaveable { mutableStateOf(false) }
    val who = store.email.ifBlank { "vault" }
    LaunchedEffect(who) {
        if (TourSeen.get(context, who)) return@LaunchedEffect
        delay(700)
        touring = true
    }

    editing?.let { (item, type) ->
        ItemEditScreen(store, item, type, codeLink = codeLink, prefill = prefill, onDone = { saved ->
            saved?.let {
                tab = Tab.VAULT
                // A new code shows up among the others, running
                if (item == null && it.payload.type == ItemType.ONE_TIME_CODE) { filter = Filter.Codes; search = ""; selectedId = null } else selectedId = it.id
            }
            editing = null; codeLink = null; prefill = emptyMap()
        })
        return
    }
    if (managingVaults) {
        VaultsScreen(store, onBack = { managingVaults = false })
        return
    }

    CompositionLocalProvider(LocalTour provides targets) {
    BoxWithConstraints(Modifier.fillMaxSize().spotlight()) {
        val layout = when { maxWidth >= 1000.dp -> Layout.EXPANDED; maxWidth >= 600.dp -> Layout.MEDIUM; else -> Layout.COMPACT }
        val detailOpen = layout == Layout.COMPACT && tab == Tab.VAULT && items.any { it.id == selectedId }
        val newItem = { tab = Tab.VAULT; creating = true }
        val content = @Composable { modifier: Modifier ->
            Box(modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End))) {
                when (tab) {
                    Tab.SHARED -> SharedScreen(store) { tab = Tab.VAULT; selectedId = it.id }
                    Tab.HEALTH -> HealthScreen(store, onOpen = { tab = Tab.VAULT; selectedId = it.id }, onChange = { editing = it to it.payload.type })
                    Tab.GENERATOR -> GeneratorScreen(onClose = null, onUse = null, onSaveAsLogin = {
                        prefill = it; editing = null to ItemType.LOGIN
                    })
                    Tab.SETTINGS -> SettingsScreen(store, onTour = { tab = Tab.VAULT; touring = true })
                    Tab.VAULT -> VaultPane(store, items, filter, { filter = it }, search, { search = it }, listState, selectedId,
                                           { selectedId = it }, onEdit = { editing = it to it.payload.type },
                                           onManageVaults = { managingVaults = true }, onAddCode = { scanSheet = true })
                }
            }
        }
        when (layout) {
            Layout.COMPACT -> Box(Modifier.fillMaxSize()) {
                // The bar covers the system's own too, and + stands above it; screens scroll behind both
                val clearance = PlusSize / 2 + BarHeight + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                CompositionLocalProvider(LocalNavClearance provides if (detailOpen) 0.dp else clearance) {
                    content(Modifier.fillMaxSize().then(if (detailOpen) Modifier else Modifier.consumeWindowInsets(WindowInsets.navigationBars)))
                }
                AnimatedVisibility(!detailOpen, Modifier.align(Alignment.BottomCenter),
                                   enter = fadeIn(tween(160)) + slideInVertically(tween(200)) { it },
                                   exit = fadeOut(tween(120)) + slideOutVertically(tween(180)) { it }) {
                    BottomBar(tab, { tab = it }, newItem)
                }
            }
            Layout.MEDIUM -> Row(Modifier.fillMaxSize()) {
                VerticalNav(store, tab, { tab = it }, newItem)
                content(Modifier.weight(1f))
            }
            Layout.EXPANDED -> Row(Modifier.fillMaxSize()) {
                Sidebar(store, items, allItems, tab, filter, onTab = { tab = it }, onFilter = { tab = Tab.VAULT; filter = it }, onNew = newItem,
                        onManageVaults = { managingVaults = true })
                content(Modifier.weight(1f))
            }
        }
        if (touring) {
            val steps = listOf(
                TourStep("A quick look around",
                         "Your vault is encrypted on this phone before anything is synced. Here's where things are; it takes under a minute.",
                         before = { tab = Tab.VAULT; selectedId = null; filter = Filter.All; search = ""; creating = false }),
                TourStep("Find anything",
                         "Search titles, usernames and websites. The button on the right narrows the list to one kind of item.",
                         target = { it["search"] }, before = { tab = Tab.VAULT; selectedId = null }),
                TourStep("Codes live with their logins",
                         "Codes shows every two-factor code in one place, counting down. Each one also sits on the login it belongs to, ready after the password.",
                         target = { it["chip.codes"] ?: it["side.codes"] }),
                TourStep("Copy without opening",
                         "The buttons on an item copy its password or one-time code in one tap. Tap the item itself for everything else.",
                         target = { it["item.first"] }),
                TourStep("Add something",
                         "Save a login, card, API key or note, or make a strong password with the generator. It's encrypted here before it's synced.",
                         target = { it["new"] }),
                TourStep("Password Health",
                         "Health points out weak and reused passwords, and checks for ones in known breaches without your passwords leaving this phone.",
                         target = { it["tab.HEALTH"] }),
                TourStep("Make it yours",
                         "Autofill, unlocking with your fingerprint, vaults and your account are in Settings. You can replay this tour from there.",
                         target = { it["tab.SETTINGS"] }),
            )
            TourOverlay(steps, targets) { touring = false; TourSeen.set(context, who) }
        }
    }
    }

    if (scanSheet) ScanCodeSheet(scanner, onDismiss = { scanSheet = false })
    scanError?.let { message ->
        InfoDialog("Can't add this code", message, onDismiss = { scanError = null })
    }
    if (creating) NewItemSheet(onDismiss = { creating = false }, onPick = { creating = false; editing = null to it },
                              onGenerate = { creating = false; tab = Tab.GENERATOR })
}

// ─── Navigation ──────────────────────────────────────────────────────────────

/** One circle in the tablet rail: solid accent when selected. */
@Composable
private fun NavDot(t: Tab, selected: Boolean, size: Dp = 50.dp, onClick: () -> Unit) {
    val p = Palette
    Box(Modifier.size(size).clip(CircleShape).background(if (selected) p.ink else p.raised).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        Icon(t.icon, t.label, tint = if (selected) p.onInk else p.text, modifier = Modifier.size(22.dp))
    }
}

/** The Ember "+" disc in a dark ring, beside the nav pill. */
@Composable
private fun PlusButton(onClick: () -> Unit) {
    val p = Palette
    Box(Modifier.size(62.dp).cardShape(CircleShape).padding(6.dp)) {
        Box(Modifier.fillMaxSize().clip(CircleShape).background(BrandGradient).clickable(onClick = onClick),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Add, "New item", tint = p.onAccent, modifier = Modifier.size(26.dp))
        }
    }
}

private val BarHeight = 66.dp
private val PlusSize = 58.dp
private val NotchGap = 6.dp
private val NotchShoulder = 10.dp
private val BarCorner = 24.dp
/** What the notch takes from the middle of the bar, shoulders included. */
private val BarCentre = 88.dp

/** The bar's outline: rounded at the top, with a round notch under + whose edges curve into the top line. */
private object BarShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val notch = (PlusSize / 2 + NotchGap).toPx()
        val shoulder = NotchShoulder.toPx()
        val corner = BarCorner.toPx()
        val middle = size.width / 2
        // The shoulder touches both the top line and the notch, so their centres are notch + shoulder apart
        val reach = sqrt((notch + shoulder) * (notch + shoulder) - shoulder * shoulder)
        val angle = Math.toDegrees(asin(shoulder / (notch + shoulder)).toDouble()).toFloat()
        Outline.Generic(Path().apply {
            moveTo(0f, size.height)
            lineTo(0f, corner)
            arcTo(Rect(0f, 0f, corner * 2, corner * 2), 180f, 90f, false)
            arcTo(Rect(Offset(middle - reach, shoulder), shoulder), -90f, 90f - angle, false)
            arcTo(Rect(Offset(middle, 0f), notch), 180f - angle, -(180f - 2 * angle), false)
            arcTo(Rect(Offset(middle + reach, shoulder), shoulder), 180f + angle, 90f - angle, false)
            arcTo(Rect(size.width - corner * 2, 0f, size.width, corner * 2), -90f, 90f, false)
            lineTo(size.width, size.height)
            close()
        })
    }
}

/**
 * Phones: a bar fixed to the bottom edge, with + raised in a notch at its centre and a line on the top edge over the
 * open tab, which slides to the next.
 */
@Composable
private fun BottomBar(tab: Tab, onTab: (Tab) -> Unit, onNew: () -> Unit) {
    val p = Palette
    val left = NavTabs.take(2)
    val right = NavTabs.drop(2)
    // Labels grow with the system's text size as far as they fit
    val density = LocalDensity.current
    Box(Modifier.fillMaxWidth()) {
        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
            // Touches on the bar's empty parts stay with it, not the list behind
            Box(Modifier.padding(top = PlusSize / 2).fillMaxWidth().shadow(12.dp, BarShape, clip = false).clip(BarShape).background(p.surface)
                    .border(1.dp, p.outline, BarShape).pointerInput(Unit) {}
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Space.sm).height(BarHeight)) {
                    val half = (maxWidth - BarCentre) / 2
                    fun centre(t: Tab): Dp = when (t) {
                        in left -> half / left.size * (left.indexOf(t) + 0.5f)
                        in right -> half + BarCentre + half / right.size * (right.indexOf(t) + 0.5f)
                        else -> maxWidth / 2
                    }
                    Row(Modifier.fillMaxSize().selectableGroup()) {
                        left.forEach { t -> BarTab(t, t == tab, Modifier.weight(1f / left.size).tourTarget("tab.${t.name}")) { onTab(t) } }
                        Spacer(Modifier.width(BarCentre))
                        right.forEach { t -> BarTab(t, t == tab, Modifier.weight(1f / right.size).tourTarget("tab.${t.name}")) { onTab(t) } }
                    }
                    // The generator opens from +, so no tab is marked while it's open
                    if (tab in NavTabs) {
                        val width = 44.dp
                        val x by animateDpAsState(centre(tab) - width / 2, tween(220), label = "indicator")
                        Box(Modifier.offset { IntOffset(x.roundToPx(), 0) }.size(width, 4.dp)
                                .clip(RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp)).background(p.ink))
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.TopCenter).size(PlusSize).tourTarget("new").shadow(10.dp, CircleShape, ambientColor = p.accent, spotColor = p.accent)
                .background(BrandGradient).clickable(role = Role.Button, onClick = onNew), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Add, "New item", tint = p.onAccent, modifier = Modifier.size(28.dp))
        }
    }
}

@Composable
private fun BarTab(t: Tab, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = Palette
    val tint by animateColorAsState(if (selected) p.link else p.muted, tween(180), label = "tab")
    // No ripple: it would fill the tab's square. The line and the colour show the tap
    Column(modifier.fillMaxHeight().selectable(selected, remember { MutableInteractionSource() }, indication = null, role = Role.Tab, onClick = onClick).padding(top = 6.dp),
           horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        Icon(t.line, null, tint = tint, modifier = Modifier.size(24.dp))
        Text(t.label, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis,
             style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, letterSpacing = 0.sp, lineHeight = 16.sp,
                                                             fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium))
    }
}

/** Tablets: a pill stood on end at the left edge. */
@Composable
private fun VerticalNav(store: PassStore, tab: Tab, onTab: (Tab) -> Unit, onNew: () -> Unit) {
    Column(Modifier.width(92.dp).fillMaxHeight()
               .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
               .padding(vertical = Space.lg),
           horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.md)) {
        LogoCircle(44.dp)
        Spacer(Modifier.weight(1f))
        Column(Modifier.cardShape(Pill).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NavTabs.forEach { t -> Box(Modifier.tourTarget("tab.${t.name}")) { NavDot(t, t == tab) { onTab(t) } } }
        }
        Box(Modifier.tourTarget("new")) { PlusButton(onNew) }
        Spacer(Modifier.weight(1f))
        RoundAction(Icons.Outlined.Lock, "Lock", { store.lock() }, bordered = true)
    }
}

/** Large screens: navigation and categories in one column. */
@Composable
private fun Sidebar(store: PassStore, items: List<Item>, allItems: List<Item>, tab: Tab, filter: Filter, onTab: (Tab) -> Unit,
                    onFilter: (Filter) -> Unit, onNew: () -> Unit, onManageVaults: () -> Unit) {
    val p = Palette
    val vaults by store.vaults.collectAsState()
    val orgs by store.orgs.collectAsState()
    val selectedVault by store.selectedVault.collectAsState()
    val types = listedTypes(items)
    Column(Modifier.width(272.dp).fillMaxHeight()
               .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
               .padding(Space.lg)) {
        Row(Modifier.fillMaxWidth().padding(bottom = Space.lg), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            LogoCircle(40.dp)
            Column(Modifier.weight(1f)) {
                Text("VaultSpec Pass", style = MaterialTheme.typography.titleLarge)
                Text(store.email, style = MaterialTheme.typography.bodySmall, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        PrimaryButton("New Item", onNew, Modifier.tourTarget("new"))
        Spacer(Modifier.height(Space.lg))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Tab.entries.forEach { t ->
                SidebarItem(if (t == Tab.HEALTH) "Password Health" else t.label, t.icon, null, t == tab && (t != Tab.VAULT || filter == Filter.All),
                            modifier = Modifier.tourTarget("tab.${t.name}")) {
                    onTab(t); if (t == Tab.VAULT) onFilter(Filter.All)
                }
            }
            Row(Modifier.padding(start = Space.lg, top = Space.xl, bottom = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Text("Vaults", style = MaterialTheme.typography.titleSmall, color = p.muted, modifier = Modifier.weight(1f))
                Text("Manage", style = MaterialTheme.typography.labelMedium, color = p.text,
                     modifier = Modifier.clip(Pill).clickable(onClick = onManageVaults).padding(horizontal = Space.md, vertical = 4.dp))
            }
            SidebarItem("All Vaults", Icons.Rounded.Apps, allItems.size, tab == Tab.VAULT && selectedVault == null) {
                store.selectVault(null); onTab(Tab.VAULT)
            }
            Orgs.groups(vaults, orgs).forEach { group ->
                group.org?.let {
                    Text(it.name, style = MaterialTheme.typography.labelMedium, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                         modifier = Modifier.padding(start = Space.lg, top = Space.md, bottom = Space.xs))
                }
                group.vaults.forEach { v ->
                    SidebarItem(v.name, vaultIcon(v.icon), allItems.count { it.vaultId == v.id }, tab == Tab.VAULT && selectedVault == v.id) {
                        store.selectVault(v.id); onTab(Tab.VAULT)
                    }
                }
            }
            Text("Categories", style = MaterialTheme.typography.titleSmall, color = p.muted,
                 modifier = Modifier.padding(start = Space.lg, top = Space.xl, bottom = Space.sm))
            SidebarItem("Codes", Icons.Rounded.Timer, items.count { it.hasCode }, tab == Tab.VAULT && filter == Filter.Codes, modifier = Modifier.tourTarget("side.codes")) { onFilter(Filter.Codes) }
            val favorites = items.count { it.payload.favorite }
            if (favorites > 0) SidebarItem("Favorites", Icons.Rounded.Star, favorites, tab == Tab.VAULT && filter == Filter.Favorites, Favorite) {
                onFilter(Filter.Favorites)
            }
            types.forEach { t ->
                SidebarItem(t.plural, t.icon, items.count { it.payload.type == t }, tab == Tab.VAULT && filter == Filter.OfType(t), t.tint) {
                    onFilter(Filter.OfType(t))
                }
            }
        }
        SecondaryButton("Lock", { store.lock() }, icon = Icons.Outlined.Lock)
    }
}

@Composable
private fun SidebarItem(label: String, icon: ImageVector, count: Int?, selected: Boolean, tint: Color? = null, modifier: Modifier = Modifier,
                        onClick: () -> Unit) {
    val p = Palette
    Row(modifier.fillMaxWidth().height(46.dp).clip(Pill).then(if (selected) Modifier.background(p.ink) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = Space.lg),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Icon(icon, null, tint = if (selected) p.onInk else tint ?: p.text, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.titleSmall, color = if (selected) p.onInk else p.text, modifier = Modifier.weight(1f), maxLines = 1)
        count?.let { Text("$it", style = MaterialTheme.typography.labelMedium, color = if (selected) p.onInk else p.muted) }
    }
}

// ─── List and detail ─────────────────────────────────────────────────────────

@Composable
private fun VaultPane(
    store: PassStore, items: List<Item>, filter: Filter, onFilter: (Filter) -> Unit, search: String, onSearch: (String) -> Unit,
    listState: LazyListState, selectedId: String?, onSelectId: (String?) -> Unit, onEdit: (Item) -> Unit, onManageVaults: () -> Unit, onAddCode: () -> Unit,
) {
    val selected = items.firstOrNull { it.id == selectedId }
    val onMoved = { moved: Item ->
        if (store.selectedVault.value != null) store.selectVault(moved.vaultId)
        onSelectId(moved.id)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 680.dp
        val roomy = maxWidth >= 1000.dp
        val list = @Composable { modifier: Modifier ->
            ItemList(store, items, filter, onFilter, search, onSearch, listState, if (wide) selectedId else null, modifier,
                     onSelect = { onSelectId(it.id) }, onManageVaults = onManageVaults, onAddCode = onAddCode)
        }
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                list(Modifier.width(if (roomy) 420.dp else 360.dp).fillMaxHeight())
                Box(Modifier.weight(1f).fillMaxHeight().padding(Space.md).card(Radius.large)) {
                    if (selected != null) ItemDetail(store, selected, wide = true, onBack = { onSelectId(null) }, onEdit = { onEdit(selected) }, onMoved = onMoved)
                    else EmptyState(Icons.Rounded.Shield, "Nothing selected", "Pick an item to see its details.", Modifier.align(Alignment.Center))
                }
            }
        } else {
            AnimatedContent(
                targetState = selected?.id, label = "list-detail",
                transitionSpec = {
                    if (targetState != null) (slideInHorizontally(tween(200)) { it / 6 } + fadeIn(tween(180))) togetherWith fadeOut(tween(120))
                    else fadeIn(tween(180)) togetherWith (slideOutHorizontally(tween(200)) { it / 6 } + fadeOut(tween(120)))
                },
            ) { id ->
                val item = id?.let { i -> items.firstOrNull { it.id == i } }
                if (item != null) ItemDetail(store, item, wide = false, onBack = { onSelectId(null) }, onEdit = { onEdit(item) }, onMoved = onMoved)
                else list(Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun ItemList(
    store: PassStore, items: List<Item>, filter: Filter, onFilter: (Filter) -> Unit, search: String, onSearch: (String) -> Unit,
    listState: LazyListState, selectedId: String?, modifier: Modifier, onSelect: (Item) -> Unit, onManageVaults: () -> Unit, onAddCode: () -> Unit,
) {
    val syncError by store.syncError.collectAsState()
    val allItems by store.items.collectAsState()
    val selectedVault by store.selectedVault.collectAsState()
    var pickingVault by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf<OrgInvite?>(null) }
    val syncing by store.syncing.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var toast by remember { mutableStateOf<String?>(null) }
    var filtering by remember { mutableStateOf(false) }
    LaunchedEffect(toast) { if (toast != null) { delay(1600); toast = null } }
    val copy = { label: String, value: String -> copySensitive(context, scope, label, value); toast = "$label copied" }
    val clearance = LocalNavClearance.current
    val p = Palette

    val sorted = items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.payload.displayTitle })
    val visible = sorted.filter { item ->
        val pl = item.payload
        val inFilter = when (val f = filter) {
            Filter.All -> true
            Filter.Codes -> item.hasCode
            Filter.Favorites -> pl.favorite
            is Filter.OfType -> pl.type == f.type
        }
        inFilter && pl.matches(search)
    }
    val home = filter == Filter.All && search.isBlank()
    val heading = when (val f = filter) {
        Filter.All -> "Results"; Filter.Codes -> "One-Time Codes"; Filter.Favorites -> "Favorites"; is Filter.OfType -> f.type.plural
    }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    if (filter == Filter.Codes) LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }

    Box(modifier) {
        LazyColumn(state = listState, contentPadding = PaddingValues(start = Space.lg, end = Space.lg, bottom = clearance + Space.md),
                   verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
            item {
                Row(Modifier.fillMaxWidth().height(72.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    VaultSwitcher(store, Modifier.weight(1f)) { pickingVault = true }
                    if (syncing) Box(Modifier.size(ControlSize.medium), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = p.text)
                    } else RoundAction(Icons.Rounded.Sync, "Sync now", { scope.launch { store.sync() } }, bordered = true)
                    RoundAction(Icons.Outlined.Lock, "Lock", { store.lock() }, bordered = true)
                }
            }
            item { Box(Modifier.tourTarget("search")) { SearchPill(search, onSearch, visible.size, filterActive = filter is Filter.OfType) { filtering = true } } }
            item { FilterChips(items, filter, onFilter) }
            item { OrgNotices(store) { joining = it } }
            syncError?.let { message ->
                item {
                    Row(Modifier.fillMaxWidth().cardShape(RoundedCornerShape(Radius.medium)).padding(horizontal = Space.lg, vertical = Space.md),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                        IconDisc(Icons.Rounded.CloudOff, tint = Warning)
                        Column(Modifier.weight(1f)) {
                            Text("Working offline", style = MaterialTheme.typography.titleSmall)
                            Text(message, style = MaterialTheme.typography.bodySmall, color = p.muted)
                        }
                    }
                }
            }
            if (filter == Filter.Codes) {
                item(key = "h-codes") { SectionTitle(heading, Modifier.padding(top = Space.sm), action = "Add Code", onAction = onAddCode) }
                if (visible.isEmpty()) item {
                    if (search.isBlank()) EmptyState(Icons.Rounded.Timer, "No one-time codes yet",
                                                     "Scan the QR code a site shows when you turn on two-factor sign-in, or add a setup key to a login.",
                                                     Modifier.fillMaxWidth().padding(top = Space.lg))
                    else EmptyState(Icons.Rounded.Search, "No matches", "Try a different search.", Modifier.fillMaxWidth().padding(top = Space.lg))
                }
                items(visible.flatMap { item -> item.payload.oneTimeCodes.map { item to it } }, key = { (item, code) -> "code-${item.id}/${code.first}" }) { (item, entry) ->
                    val (_, label, code) = entry
                    CodeRow(item, label.takeIf { item.payload.oneTimeCodes.size > 1 }, code, now, item.id == selectedId, onOpen = { onSelect(item) }) {
                        copy("Code", code.code(System.currentTimeMillis())); store.report(Reported.COPIED, item)
                    }
                }
            } else if (visible.isEmpty()) {
                item {
                    EmptyState(if (search.isBlank()) Icons.Rounded.Shield else Icons.Rounded.Search,
                               if (search.isBlank()) "Nothing here yet" else "No matches",
                               if (search.isBlank()) (if (selectedVault != null) "This vault is empty. Tap + to add something to it."
                                                      else "Tap + to add a login, card, API key or note. It's encrypted on this device before it's synced.")
                               else "Try a different search.", Modifier.fillMaxWidth().padding(top = Space.lg))
                }
            } else {
                val favorites = visible.filter { it.payload.favorite }
                if (home && favorites.isNotEmpty()) {
                    item(key = "h-fav") {
                        SectionTitle("Favorites", Modifier.padding(top = Space.sm), action = if (favorites.size > 3) "See All" else null,
                                     onAction = { onFilter(Filter.Favorites) })
                    }
                    items(favorites.take(3), key = { "fav-${it.id}" }) { item ->
                        Box(if (item.id == favorites.first().id) Modifier.tourTarget("item.first") else Modifier) { ItemCard(item, item.id == selectedId, onCopy = { label, value -> copy(label, value); store.report(Reported.COPIED, item) }) { onSelect(item) } }
                    }
                }
                item(key = "h-all") {
                    SectionTitle(if (home) "All Items" else heading, Modifier.padding(top = Space.sm), action = "${visible.size}")
                }
                val tagFirst = !(home && favorites.isNotEmpty())
                items(visible, key = { "all-${it.id}" }) { item ->
                    Box(if (tagFirst && item.id == visible.first().id) Modifier.tourTarget("item.first") else Modifier) { ItemCard(item, item.id == selectedId, onCopy = { label, value -> copy(label, value); store.report(Reported.COPIED, item) }) { onSelect(item) } }
                }
            }
        }
        PassSnackbar(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = clearance + Space.md))
    }

    joining?.let { JoinOrgSheet(store, it, onDismiss = { joining = null }) }
    if (filtering) FilterSheet(items, filter, { onFilter(it); filtering = false }, { filtering = false })
    if (pickingVault) VaultPickerSheet(store, allItems, onDismiss = { pickingVault = false },
                                       onManage = { pickingVault = false; onManageVaults() })
}

@Composable
private fun SearchPill(value: String, onChange: (String) -> Unit, results: Int, filterActive: Boolean, onFilter: () -> Unit) {
    val p = Palette
    var focused by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(ControlSize.large).cardShape(Pill)
            .then(if (focused) Modifier.border(1.5.dp, p.accent, Pill) else Modifier)
            .padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, tint = p.text, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(Space.md))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text("Search", style = MaterialTheme.typography.bodyLarge, color = p.muted)
            BasicTextField(value, onChange, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text),
                           cursorBrush = SolidColor(p.accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                           modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused })
        }
        if (value.isNotEmpty()) {
            Kbd("$results")
            RoundAction(Icons.Rounded.Close, "Clear search", { onChange("") })
        }
        Box(Modifier.size(ControlSize.medium).clip(CircleShape).background(if (filterActive) p.ink else p.raised).clickable(onClick = onFilter),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Tune, "Filter", tint = if (filterActive) p.onInk else p.text, modifier = Modifier.size(20.dp))
        }
    }
}

/** One item as its own pill card: disc icon, title, subtitle and quick-copy actions. */
@Composable
private fun ItemCard(item: Item, selected: Boolean, onCopy: (String, String) -> Unit, onClick: () -> Unit) {
    val p = Palette
    val pl = item.payload
    val code = remember(pl) { pl.oneTimeSetup?.let(OneTimeCode::parse) }
    val secret = pl.primarySecret
    Row(Modifier.fillMaxWidth().card(Radius.medium, selected).clickable(onClick = onClick).padding(start = 14.dp, end = Space.sm, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        ItemIcon(pl, 48.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(pl.displayTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                     modifier = Modifier.weight(1f, fill = false))
                if (pl.favorite) Icon(Icons.Rounded.Star, null, tint = Favorite, modifier = Modifier.padding(start = 6.dp).size(14.dp))
            }
            Text(pl.subtitle.ifBlank { pl.type.label }, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                 overflow = TextOverflow.Ellipsis, color = p.muted)
        }
        if (code != null) RoundAction(Icons.Rounded.Schedule, "Copy one-time code", { onCopy("One-time code", code.code()) }, tint = p.text)
        if (secret != null) RoundAction(Icons.Rounded.ContentCopy, "Copy ${secret.first.label}", { onCopy(secret.first.label, secret.second) }, tint = p.text)
    }
}

/** The quick ways into the list. A kind picked in the filter sheet joins them until it's cleared. */
@Composable
private fun FilterChips(items: List<Item>, filter: Filter, onFilter: (Filter) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        FilterChip("All", null, filter == Filter.All) { onFilter(Filter.All) }
        Box(Modifier.tourTarget("chip.codes")) { FilterChip("Codes", Icons.Rounded.Timer, filter == Filter.Codes) { onFilter(Filter.Codes) } }
        if (filter == Filter.Favorites || items.any { it.payload.favorite }) FilterChip("Favorites", Icons.Rounded.Star, filter == Filter.Favorites) { onFilter(Filter.Favorites) }
        if (filter is Filter.OfType) FilterChip(filter.type.plural, filter.type.icon, true, clear = true) { onFilter(Filter.All) }
    }
}

@Composable
private fun FilterChip(label: String, icon: ImageVector?, selected: Boolean, clear: Boolean = false, onClick: () -> Unit) {
    val p = Palette
    val tint = if (selected) p.onInk else p.text
    Row(Modifier.height(38.dp).cardShape(Pill, color = if (selected) p.ink else null).selectable(selected, role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        icon?.let { Icon(it, null, tint = tint, modifier = Modifier.size(16.dp)) }
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
        if (clear) Icon(Icons.Rounded.Close, "Clear filter", tint = tint, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun FilterSheet(items: List<Item>, filter: Filter, onPick: (Filter) -> Unit, onDismiss: () -> Unit) {
    val p = Palette
    val types = listedTypes(items)
    val check = @Composable { on: Boolean -> if (on) Icon(Icons.Rounded.Check, "Selected", tint = p.text) }
    PassSheet(onDismiss, "Filter", "Show one kind of item.") {
        SheetRow("All Items", "${items.size}", { onPick(Filter.All) }, { check(filter == Filter.All) }) { IconDisc(Icons.Rounded.Apps, size = 44.dp) }
        val codes = items.count { it.hasCode }
        if (codes > 0) SheetRow("Codes", "$codes", { onPick(Filter.Codes) }, { check(filter == Filter.Codes) }) { IconDisc(Icons.Rounded.Timer, size = 44.dp) }
        val favorites = items.count { it.payload.favorite }
        if (favorites > 0) SheetRow("Favorites", "$favorites", { onPick(Filter.Favorites) }, { check(filter == Filter.Favorites) }) {
            IconDisc(Icons.Rounded.Star, tint = Favorite, size = 44.dp)
        }
        types.forEach { t ->
            SheetRow(t.plural, "${items.count { it.payload.type == t }}", { onPick(Filter.OfType(t)) }, { check(filter == Filter.OfType(t)) }) {
                TypeTile(t, 44.dp)
            }
        }
    }
}

/** The "what are you adding?" sheet: every item type, grouped, with a line about what it holds. */
@Composable
private fun NewItemSheet(onDismiss: () -> Unit, onPick: (ItemType) -> Unit, onGenerate: () -> Unit) {
    PassSheet(onDismiss, "New item", "Choose what you're saving. Any item can hold extra fields and sections.") {
        SheetRow("Generator", "Make a password, username or PIN", onGenerate) { IconDisc(Icons.Rounded.Password, Accent, 44.dp) }
        newItemGroups.forEach { (group, types) ->
            SheetHeading(group)
            types.forEach { type -> SheetRow(type.label, type.blurb, { onPick(type) }) { TypeTile(type, 44.dp) } }
        }
    }
}
