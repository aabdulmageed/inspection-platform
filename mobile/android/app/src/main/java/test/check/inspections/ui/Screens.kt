package test.check.inspections.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import test.check.inspections.data.*
import kotlin.time.Duration.Companion.milliseconds

val Navy = Color(0xFF134486)
val Green = Color(0xFF39B045)
val IssueRed = Color(0xFFC0392B)

// Fully specify the scheme so Material 3 doesn't tint surfaces purple — neutral
// greys + brand accents, matching the iOS look.
fun brandColors() = lightColorScheme(
    primary = Navy,
    onPrimary = Color.White,
    secondary = Green,
    onSecondary = Color.White,
    background = Color(0xFFF2F3F5),          // ~ iOS systemGroupedBackground
    onBackground = Color(0xFF1A1A1A),
    surface = Color.White,
    onSurface = Color(0xFF1A1A1A),
    surfaceVariant = Color(0xFFECEEF1),      // neutral card / field background
    onSurfaceVariant = Color(0xFF45484C),
    secondaryContainer = Color(0xFFD8E6FB),  // selected chip: light navy (not purple)
    onSecondaryContainer = Navy,
    outline = Color(0xFFC4C8CD),
    error = IssueRed,
    onError = Color.White,
)

internal val DISCIPLINES = listOf("CIVIL", "ELECTRICAL", "PLUMBING", "PEST_OTHER")
internal val PROPERTY_TYPES = listOf("APARTMENT", "HOUSE")
internal fun propertyTypeLabel(t: String) = Loc.str(when (t) { "APARTMENT" -> "Apartment"; "HOUSE" -> "House"; else -> t })

internal fun disciplineLabel(d: String) = Loc.str(
    when (d) {
        "CIVIL" -> "Civil"
        "ELECTRICAL" -> "Electrical"
        "PLUMBING" -> "Plumbing"
        "PEST_OTHER" -> "Pest / Other"
        else -> d
    }
)
internal fun statusLabel(s: String) = Loc.str(
    when (s) {
        "DRAFT" -> "Draft"
        "IN_PROGRESS" -> "In progress"
        "IN_REVIEW" -> "In review"
        "COMPLETED" -> "Completed"
        "REPORTED" -> "Reported"
        "PENDING" -> "Pending"
        "SIGNED" -> "Signed"
        else -> s
    }
)

// MARK: Login
@Composable
fun LoginScreen(backend: Backend) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(value = false) }
    val scope = rememberCoroutineScope()

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.Home, null, tint = Navy, modifier = Modifier.size(48.dp))
        Text(tr("CHECK House Inspections"), color = Color.Gray, modifier = Modifier.padding(bottom = 24.dp))
        Text(
            tr("Sign in"),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(email, { email = it }, label = { Text(tr("Email")) },
            keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email),
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(password, { password = it }, label = { Text(tr("Password")) },
            visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        error?.let { Text(it, color = IssueRed, style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                busy = true; error = null
                scope.launch {
                    try { backend.login(email.trim(), password) }
                    catch (_: java.io.IOException) { error = Loc.str("Can't reach the server.") }
                    catch (_: Exception) { error = Loc.str("Invalid email or password") }
                    busy = false
                }
            },
            enabled = !busy && email.isNotBlank() && password.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (busy) tr("Signing in…") else tr("Sign in")) }
        Text(tr("Demo: admin@check.test / password123"), style = MaterialTheme.typography.bodySmall,
            color = Color.Gray, modifier = Modifier.padding(top = 8.dp))
        LanguageToggle()
    }
}

// MARK: Home (My Day for inspectors, Reports for staff)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    backend: Backend,
    onNew: () -> Unit = {},
    onUsers: () -> Unit = {},
    onOpen: (String) -> Unit,
) {
    val user by backend.user.collectAsState()
    val isInspector = user?.role == "INSPECTOR"
    val isStaff = (user?.role == "ADMIN") || (user?.role == "MANAGER")
    var items by remember { mutableStateOf<List<InspectionSummary>>(emptyList()) }
    var loading by remember { mutableStateOf(value = true) }
    var date by remember { mutableStateOf(java.time.LocalDate.now()) }
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    // Reload whenever we come back to this screen (e.g. after signing in a detail).
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refresh++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(date, refresh) {
        loading = items.isEmpty()
        items = try {
            if (isInspector) backend.api.agenda(date.toString()) else backend.api.inspections()
        } catch (_: Exception) { items }
        loading = false
    }

    val shown = items.filter { job ->
        ((query.isBlank() ||
            job.property.client.name.contains(query, ignoreCase = true) ||
            job.property.address.contains(query, ignoreCase = true)) &&
            ((statusFilter == null) || (job.status == statusFilter)))
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (isInspector) tr("My Day") else tr("Inspections")) },
            navigationIcon = {
                if (isStaff) IconButton(onClick = onUsers) { Icon(Icons.Default.Group, "Team") }
            },
            actions = {
                val ctx = LocalContext.current
                // Compact language switch so the bar isn't crowded.
                TextButton(onClick = { Loc.toggle(ctx) }) { Text(if (Loc.lang == "ar") "EN" else "ع") }
                if (isStaff) IconButton(onClick = onNew) { Icon(Icons.Default.Add, "New inspection") }
                TextButton(onClick = { scope.launch { backend.logout() } }) { Text(tr("Log out")) }
            }
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            SyncBanner(backend)
            // Inspectors can browse their agenda by date (like web/iOS).
            if (isInspector) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { date = date.minusDays(1) }) { Icon(Icons.Default.ChevronLeft, "previous day") }
                    Text(
                    date.format(java.time.format.DateTimeFormatter.ofPattern(
                        "EEE, d MMM yyyy", java.util.Locale(if (Loc.lang == "ar") "ar" else "en"))),
                        fontWeight = FontWeight.SemiBold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { date = date.plusDays(1) }) { Icon(Icons.Default.ChevronRight, "next day") }
                    TextButton(onClick = { date = java.time.LocalDate.now() }) { Text(tr("Today")) }
                }
            }
            // Staff dashboard: stats, search, status filter (like the web).
            if (isStaff) {
                val inProg = items.count { it.status == "IN_PROGRESS" }
                val comp = items.count { it.status == "COMPLETED" || it.status == "REPORTED" }
                val issues = items.sumOf { it.issuesCount ?: 0 }
                Column(Modifier.padding(horizontal = 12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(tr("Total") to items.size, tr("In progress") to inProg,
                            tr("Completed") to comp, tr("Open issues") to issues).forEach { (lbl, v) ->
                            Card(Modifier.weight(1f)) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(v.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                                color = if (lbl == tr("Open issues") && v > 0) IssueRed else Navy)
                                    Text(lbl, style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        query, { query = it }, singleLine = true,
                        placeholder = { Text(tr("Search customer or address…")) },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = statusFilter == null, onClick = { statusFilter = null }, label = { Text(tr("All")) })
                        listOf("DRAFT", "IN_PROGRESS", "IN_REVIEW", "COMPLETED", "REPORTED").forEach { s ->
                            FilterChip(selected = statusFilter == s,
                                onClick = { statusFilter = if (statusFilter == s) null else s },
                                label = { Text(statusLabel(s)) })
                        }
                    }
                }
            }
            if (loading) {
                Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (shown.isEmpty()) item { Text(tr("Nothing to show."), color = Color.Gray) }
                    items(shown) { job -> JobCard(job) { onOpen(job.id) } }
                }
            }
        }
    }
}

@Composable
private fun JobCard(job: InspectionSummary, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(job.property.client.name, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Pill(statusLabel(job.myStatus ?: job.status), if ((job.myStatus ?: job.status) == "SIGNED") Green else Navy)
            }
            Text(job.property.address, color = Color.Gray, style = MaterialTheme.typography.bodyMedium)
            if (job.assignments.isNotEmpty())
                Text(job.assignments.joinToString(" · ") { disciplineLabel(it.discipline) },
                    color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Pill(text: String, color: Color) {
    Surface(color = color, shape = MaterialTheme.shapes.small) {
        Text(text, color = Color.White, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

/** Offline / pending-sync strip. Hidden when online with an empty outbox. */
@Composable
fun SyncBanner(backend: Backend) {
    val online by backend.online.collectAsState()
    val pending by backend.pendingCount.collectAsState()
    val scope = rememberCoroutineScope()
    if (online && pending == 0) return
    val text = when {
        !online && pending > 0 -> "Offline · $pending change${if (pending == 1) "" else "s"} will sync"
        !online -> "Offline · showing saved data"
        else -> "Syncing $pending pending change${if (pending == 1) "" else "s"}…"
    }
    Surface(color = if (online) Navy else IssueRed, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            if (online && pending > 0) {
                TextButton(onClick = { scope.launch { backend.flushOutbox() } }) {
                    Text(tr("Sync now"), color = Color.White, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

// MARK: Detail
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(backend: Backend, id: String, onEditTeam: (String) -> Unit = {}, onBack: () -> Unit) {
    val user by backend.user.collectAsState()
    var detail by remember { mutableStateOf<InspectionDetail?>(null) }
    var activeRoom by remember { mutableStateOf<String?>(null) }
    var signing by remember { mutableStateOf(value = false) }
    var showAddRoom by remember { mutableStateOf(value = false) }
    var showAddCheck by remember { mutableStateOf(value = false) }
    var lightboxUrl by remember { mutableStateOf<String?>(null) }
    var confirmPhotoId by remember { mutableStateOf<String?>(null) }
    var confirmRoomId by remember { mutableStateOf<String?>(null) }
    var confirmItemId by remember { mutableStateOf<String?>(null) }
    var confirmDeleteInspection by remember { mutableStateOf(false) }
    var showRequestChanges by remember { mutableStateOf(false) }
    var generating by remember { mutableStateOf(false) }
    var emailing by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // Photo capture → annotate → upload
    var pendingBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var photoItemId by remember { mutableStateOf<String?>(null) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }

    suspend fun reload() { detail = try { backend.api.inspection(id) } catch (_: Exception) { detail } }
    // Optimistic local status edit so offline changes don't blink back.
    fun patchStatus(itemId: String, s: String) {
        val cur = detail ?: return
        detail = cur.copy(rooms = cur.rooms.map { r ->
            r.copy(items = r.items.map { if (it.id == itemId) it.copy(status = s) else it })
        })
    }
    fun removePhotoLocal(photoId: String) {
        val cur = detail ?: return
        detail = cur.copy(rooms = cur.rooms.map { r ->
            r.copy(items = r.items.map { it.copy(photos = it.photos.filter { p -> p.id != photoId }) })
        })
    }
    fun patchPhotoNoteLocal(photoId: String, note: String) {
        val cur = detail ?: return
        detail = cur.copy(rooms = cur.rooms.map { r ->
            r.copy(items = r.items.map { it.copy(photos = it.photos.map { p -> if (p.id == photoId) p.copy(note = note) else p }) })
        })
    }
    fun patchNoteLocal(itemId: String, note: String) {
        val cur = detail ?: return
        detail = cur.copy(rooms = cur.rooms.map { r ->
            r.copy(items = r.items.map { if (it.id == itemId) it.copy(note = note) else it })
        })
    }
    fun runApi(block: suspend () -> Unit) {
        scope.launch {
            try { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() } } catch (_: Exception) {
                snackbar.showSnackbar(Loc.str("Couldn't save — check your connection."))
            }
            if (backend.online.value) reload()
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) cameraUri?.let { uri -> scope.launch { pendingBitmap = decodeBitmap(context, uri) } }
    }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { scope.launch { pendingBitmap = decodeBitmap(context, it) } }
    }

    LaunchedEffect(id) { reload() }

    // Kick off a PDF build on the server, then poll until the worker stores it.
    fun generateReport() {
        if (generating) return
        generating = true
        scope.launch {
            val before = detail?.report?.generatedAt
            try {
                backend.api.generateReport(id, if (Loc.lang == "ar") "ar" else "en")
                snackbar.showSnackbar(Loc.str("Generating report…"))
                var done = false
                var tries = 0
                while (!done && tries < 30) {
                    kotlinx.coroutines.delay(2500.milliseconds)
                    tries++
                    val d2 = runCatching { backend.api.inspection(id) }.getOrNull()
                    if (d2?.report?.generatedAt != null && d2.report.generatedAt != before) {
                        detail = d2; done = true
                    }
                }
                snackbar.showSnackbar(Loc.str(if (done) "Report ready ✓" else "Could not generate the report"))
            } catch (_: Exception) {
                snackbar.showSnackbar(Loc.str("Could not generate the report"))
            }
            generating = false
        }
    }

    val canManage = user?.role == "ADMIN" || user?.role == "MANAGER"
    val d = detail
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(tr("Inspection")) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                actions = {
                    if (canManage) IconButton(onClick = { confirmDeleteInspection = true }) {
                        Icon(Icons.Default.Delete, tr("Delete inspection"), tint = Color.Gray)
                    }
                },
            )
        },
    ) { pad ->
        if (d == null) { Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) { CircularProgressIndicator() }; return@Scaffold }

        val locked = d.status == "COMPLETED" || d.status == "REPORTED"
        val isInspector = user?.role == "INSPECTOR"
        val canApprove = !locked && (user?.role == "ADMIN" || (user?.role == "MANAGER" && d.status == "IN_REVIEW"))
        val assignedMe = d.assignments.any { it.discipline == user?.discipline }
        val canContribute = !locked && (user?.role == "ADMIN" || user?.role == "MANAGER" || (isInspector && assignedMe))
        // Show every room (rooms are property-wide), keeping only this inspector's
        // own-discipline checks inside each — so a room they/another discipline
        // just created stays visible and they can add their checks to it.
        val rooms = if (isInspector) d.rooms.map { r -> r.copy(items = r.items.filter { it.discipline == user?.discipline }) }
            else d.rooms
        val room = rooms.firstOrNull { it.id == activeRoom } ?: rooms.firstOrNull()

        Box(Modifier.fillMaxSize()) {
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {

            Card { Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(d.property.client.name, style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Pill(statusLabel(d.status), Navy)
                }
                Text(d.property.address, color = Color.Gray)
                if (locked) Text(tr("🔒 Approved & locked"), color = Green, fontWeight = FontWeight.Bold)
                if (canManage) {
                    Row(
                        Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = { generateReport() }, enabled = !generating) {
                            Text(if (generating) tr("Generating report…") else tr("Generate report"))
                        }
                        d.report?.let { rep ->
                            OutlinedButton(onClick = {
                                context.startActivity(android.content.Intent(
                                    android.content.Intent.ACTION_VIEW, rep.pdfUrl.toUri()))
                            }) { Text(tr("Download report")) }
                            OutlinedButton(enabled = !emailing, onClick = {
                                emailing = true
                                scope.launch {
                                    try {
                                        backend.api.emailReport(id, if (Loc.lang == "ar") "ar" else "en")
                                        snackbar.showSnackbar(Loc.str("Report emailed ✓"))
                                    } catch (e: Exception) { snackbar.showSnackbar(Loc.str("Could not send the email")) }
                                    emailing = false
                                }
                            }) { Text(if (emailing) "…" else tr("Email to customer")) }
                        }
                        if (!locked) {
                            OutlinedButton(onClick = { onEditTeam(id) }) { Text(tr("Edit schedule & team")) }
                        }
                        if (d.status == "IN_REVIEW") {
                            OutlinedButton(onClick = { showRequestChanges = true }) { Text(tr("Request changes")) }
                        }
                    }
                }
            } }

            // Manager feedback (request-changes comments) — inspectors need to see these.
            if (d.reviewComments.isNotEmpty()) {
                Text(tr("Review comments"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                d.reviewComments.forEach { c ->
                    Card { Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.authorName, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            c.discipline?.let { Text(disciplineLabel(it), color = Color.Gray, style = MaterialTheme.typography.labelSmall) }
                        }
                        Text(c.text)
                    } }
                }
            }

            // Room chips
            if (rooms.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    rooms.forEach { r ->
                        FilterChip(selected = room?.id == r.id, onClick = { activeRoom = r.id }, label = { Text(r.name) })
                    }
                }
            }
            if (canContribute) {
                TextButton(onClick = { showAddRoom = true }) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(4.dp)); Text(tr("Add room"))
                }
            }

            // Active room items
            room?.let { rm ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(rm.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f))
                    if (canContribute) {
                        IconButton(onClick = { confirmRoomId = rm.id }) {
                            Icon(Icons.Default.Delete, tr("Delete room"), tint = Color.Gray)
                        }
                    }
                }
                rm.items.forEach { item ->
                    val editable = !locked && (!isInspector || user?.discipline == item.discipline)
                    Card { Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(item.component, fontWeight = FontWeight.SemiBold)
                                Text(disciplineLabel(item.discipline), color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                            }
                            StatusMenu(item.status, editable) { s ->
                                patchStatus(item.id, s)
                                runApi { backend.api.updateItem(item.id, UpdateItemBody(status = s)) }
                            }
                            if (editable) {
                                IconButton(onClick = { confirmItemId = item.id }) {
                                    Icon(Icons.Default.Delete, tr("Delete check"), tint = Color.Gray)
                                }
                            }
                        }
                        // Check-level note (goes under the check in the PDF report).
                        if (editable) {
                            var itemNote by remember(item.id) { mutableStateOf(item.note ?: "") }
                            OutlinedTextField(
                                value = itemNote, onValueChange = { itemNote = it },
                                placeholder = { Text(tr("Add a note…")) },
                                textStyle = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                                    .onFocusChanged { f ->
                                        if (!f.isFocused && itemNote != (item.note ?: "")) {
                                            patchNoteLocal(item.id, itemNote)
                                            scope.launch {
                                                try { backend.api.updateItem(item.id, UpdateItemBody(note = itemNote)) }
                                                catch (e: Exception) { snackbar.showSnackbar(Loc.str("Couldn't save — check your connection.")) }
                                            }
                                        }
                                    },
                            )
                        } else {
                            val note = item.note
                            if (!note.isNullOrEmpty()) {
                                Text(note, color = Color.Gray, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                        if (item.photos.isNotEmpty()) {
                            Row(
                                Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                item.photos.forEach { p ->
                                    Column(Modifier.width(96.dp)) {
                                        Box {
                                            AsyncImage(
                                                model = p.url, contentDescription = null,
                                                modifier = Modifier.size(width = 96.dp, height = 72.dp)
                                                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                                                    .clickable { lightboxUrl = p.url }
                                            )
                                            if (editable) {
                                                Surface(
                                                    color = IssueRed, shape = androidx.compose.foundation.shape.CircleShape,
                                                    modifier = Modifier.align(Alignment.TopEnd).size(20.dp)
                                                        .clickable { confirmPhotoId = p.id }
                                                ) {
                                                    Icon(Icons.Default.Close, "Remove photo", tint = Color.White,
                                                        modifier = Modifier.padding(2.dp))
                                                }
                                            }
                                        }
                                        if (editable) {
                                            // Keyed on id only, so a background reload can't wipe in-progress typing.
                                            var noteText by remember(p.id) { mutableStateOf(p.note ?: "") }
                                            OutlinedTextField(
                                                value = noteText,
                                                onValueChange = { noteText = it },
                                                placeholder = { Text(tr("Photo note…"), style = MaterialTheme.typography.bodySmall) },
                                                textStyle = MaterialTheme.typography.bodySmall,
                                                singleLine = true,
                                                modifier = Modifier.width(96.dp).padding(top = 4.dp)
                                                    .onFocusChanged { f ->
                                                        if (!f.isFocused && noteText != (p.note ?: "")) {
                                                            patchPhotoNoteLocal(p.id, noteText)
                                                            scope.launch {
                                                                try { backend.api.updatePhotoNote(p.id, UpdatePhotoBody(noteText)) }
                                                                catch (e: Exception) { snackbar.showSnackbar(Loc.str("Couldn't save — check your connection.")) }
                                                            }
                                                        }
                                                    }
                                            )
                                        } else {
                                            val photoNote = p.note
                                            if (!photoNote.isNullOrEmpty()) {
                                                Text(
                                                    photoNote, style = MaterialTheme.typography.bodySmall, color = Color.Gray,
                                                    modifier = Modifier.width(96.dp).padding(top = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (editable) {
                            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                TextButton(onClick = {
                                    photoItemId = item.id
                                    val uri = createCameraUri(context); cameraUri = uri; cameraLauncher.launch(uri)
                                }) { Icon(Icons.Default.PhotoCamera, null); Spacer(Modifier.width(4.dp)); Text(tr("Take photo")) }
                                TextButton(onClick = {
                                    photoItemId = item.id; galleryLauncher.launch("image/*")
                                }) { Icon(Icons.Default.Photo, null); Spacer(Modifier.width(4.dp)); Text(tr("Choose")) }
                            }
                        }
                    } }
                }
                if (canContribute) {
                    TextButton(onClick = { showAddCheck = true }) {
                        Icon(Icons.Default.Add, null); Spacer(Modifier.width(4.dp)); Text(tr("Add check"))
                    }
                }
            }

            // Signatures
            Text(tr("Signatures"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            d.assignments.forEach { a ->
                val signed = d.signatures.any { it.discipline == a.discipline }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(disciplineLabel(a.discipline), fontWeight = FontWeight.SemiBold)
                        Text(a.inspector.name, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                    }
                    when {
                        signed -> Icon(Icons.Default.CheckCircle, null, tint = Green)
                        isInspector && user?.discipline == a.discipline && !locked ->
                            Button(onClick = { signing = true }) { Text(tr("Sign")) }
                        else -> Pill(statusLabel(a.status), Color.Gray)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Manager approval"), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                when {
                    d.signatures.any { it.isManager } -> Icon(Icons.Default.CheckCircle, null, tint = Green)
                    canApprove -> Button(onClick = { signing = true }) { Text(tr("Approve & sign")) }
                    else -> Pill(statusLabel(d.status), Color.Gray)
                }
            }
        }

        if (signing) {
            SignatureDialog(onDismiss = { signing = false }) { dataUri ->
                signing = false
                runApi { backend.api.sign(id, SignBody(dataUri)) }
            }
        }

        pendingBitmap?.let { bmp ->
            AnnotateOverlay(bitmap = bmp, onCancel = { pendingBitmap = null }) { flattened ->
                val target = photoItemId
                pendingBitmap = null
                if (target != null) runApi { backend.api.uploadPhoto(target, bitmapToPart(flattened)) }
            }
        }

        if (showAddRoom) {
            var name by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { showAddRoom = false },
                title = { Text(tr("Add room")) },
                text = { OutlinedTextField(name, { name = it }, label = { Text(tr("Room name")) }, singleLine = true) },
                confirmButton = {
                    TextButton(enabled = name.isNotBlank(), onClick = {
                        val n = name.trim(); showAddRoom = false
                        runApi { backend.api.addRoom(id, AddRoomBody(n)) }
                    }) { Text(tr("Add")) }
                },
                dismissButton = { TextButton(onClick = { showAddRoom = false }) { Text(tr("Cancel")) } }
            )
        }

        if (showAddCheck) {
            val targetRoom = room?.id
            var comp by remember { mutableStateOf("") }
            var disc by remember { mutableStateOf("CIVIL") }
            var discOpen by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { showAddCheck = false },
                title = { Text(tr("Add check")) },
                text = {
                    Column {
                        OutlinedTextField(comp, { comp = it }, label = { Text(tr("Check name")) }, singleLine = true)
                        if (!isInspector) {
                            Spacer(Modifier.height(8.dp))
                            Box {
                                OutlinedButton(onClick = { discOpen = true }) { Text(disciplineLabel(disc)) }
                                DropdownMenu(expanded = discOpen, onDismissRequest = { discOpen = false }) {
                                    DISCIPLINES.forEach { dd ->
                                        DropdownMenuItem(text = { Text(disciplineLabel(dd)) }, onClick = { disc = dd; discOpen = false })
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = comp.isNotBlank() && targetRoom != null, onClick = {
                        val c = comp.trim(); showAddCheck = false
                        runApi { backend.api.addCheck(targetRoom!!, AddItemBody(c, if (isInspector) null else disc)) }
                    }) { Text(tr("Add")) }
                },
                dismissButton = { TextButton(onClick = { showAddCheck = false }) { Text(tr("Cancel")) } }
            )
        }

        confirmPhotoId?.let { pid ->
            AlertDialog(
                onDismissRequest = { confirmPhotoId = null },
                title = { Text(tr("Delete")) },
                text = { Text(tr("Remove this photo?")) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmPhotoId = null
                        removePhotoLocal(pid)
                        runApi { backend.api.deletePhoto(pid) }
                    }) { Text(tr("Delete")) }
                },
                dismissButton = { TextButton(onClick = { confirmPhotoId = null }) { Text(tr("Cancel")) } }
            )
        }

        confirmRoomId?.let { rid ->
            AlertDialog(
                onDismissRequest = { confirmRoomId = null },
                title = { Text(tr("Delete room")) },
                text = { Text(tr("Delete this room and all its checks? This cannot be undone.")) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmRoomId = null
                        activeRoom = null
                        runApi { backend.api.deleteRoom(rid) }
                    }) { Text(tr("Delete")) }
                },
                dismissButton = { TextButton(onClick = { confirmRoomId = null }) { Text(tr("Cancel")) } }
            )
        }

        confirmItemId?.let { iid ->
            AlertDialog(
                onDismissRequest = { confirmItemId = null },
                title = { Text(tr("Delete check")) },
                text = { Text(tr("Delete this check and its photos? This cannot be undone.")) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmItemId = null
                        runApi { backend.api.deleteItem(iid) }
                    }) { Text(tr("Delete")) }
                },
                dismissButton = { TextButton(onClick = { confirmItemId = null }) { Text(tr("Cancel")) } }
            )
        }

        if (showRequestChanges) {
            var text by remember { mutableStateOf("") }
            var target by remember { mutableStateOf<String?>(null) }
            var targetOpen by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { showRequestChanges = false },
                title = { Text(tr("Request changes")) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(text, { text = it }, minLines = 3,
                            placeholder = { Text(tr("Write your comment for the inspector…")) })
                        Box {
                            OutlinedButton(onClick = { targetOpen = true }) {
                                Text(target?.let { disciplineLabel(it) } ?: tr("Whole team"))
                            }
                            DropdownMenu(expanded = targetOpen, onDismissRequest = { targetOpen = false }) {
                                DropdownMenuItem(text = { Text(tr("Whole team")) }, onClick = { target = null; targetOpen = false })
                                DISCIPLINES.forEach { dd ->
                                    DropdownMenuItem(text = { Text(disciplineLabel(dd)) }, onClick = { target = dd; targetOpen = false })
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = text.isNotBlank(), onClick = {
                        val t = text.trim(); showRequestChanges = false
                        scope.launch {
                            try {
                                backend.api.requestChanges(id, RequestChangesBody(t, target))
                                snackbar.showSnackbar(Loc.str("Sent back ✓"))
                            } catch (e: Exception) { snackbar.showSnackbar(Loc.str("Couldn't save — check your connection.")) }
                            if (backend.online.value) reload()
                        }
                    }) { Text(tr("Send back")) }
                },
                dismissButton = { TextButton(onClick = { showRequestChanges = false }) { Text(tr("Cancel")) } }
            )
        }

        if (confirmDeleteInspection) {
            AlertDialog(
                onDismissRequest = { confirmDeleteInspection = false },
                title = { Text(tr("Delete inspection")) },
                text = { Text(tr("Delete this inspection and its report? This cannot be undone.")) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDeleteInspection = false
                        scope.launch {
                            try { backend.api.deleteInspection(id); onBack() }
                            catch (e: Exception) { snackbar.showSnackbar(Loc.str("Couldn't save — check your connection.")) }
                        }
                    }) { Text(tr("Delete")) }
                },
                dismissButton = { TextButton(onClick = { confirmDeleteInspection = false }) { Text(tr("Cancel")) } }
            )
        }

        // Full-screen photo viewer; tap or system back to close.
        lightboxUrl?.let { url ->
            androidx.activity.compose.BackHandler { lightboxUrl = null }
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.93f))
                    .clickable { lightboxUrl = null },
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = url, contentDescription = null,
                    modifier = Modifier.fillMaxSize().padding(12.dp),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                )
            }
        }
        }
    }
}

@Composable
private fun StatusMenu(status: String?, enabled: Boolean, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = Loc.str(when (status) { "GOOD" -> "Good"; "ISSUE" -> "Issue"; "NA" -> "N/A"; else -> "—" })
    Box {
        TextButton(onClick = { if (enabled) open = true }, enabled = enabled) {
            Text(label, color = if (status == "ISSUE") IssueRed else if (status == "GOOD") Green else Color.Unspecified,
                fontWeight = FontWeight.Bold)
        }
        DropdownMenu(open, { open = false }) {
            listOf("GOOD" to "Good", "ISSUE" to "Issue", "NA" to "N/A").forEach { (v, t) ->
                DropdownMenuItem(text = { Text(tr(t)) }, onClick = { open = false; onPick(v) })
            }
        }
    }
}

