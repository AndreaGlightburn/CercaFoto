package eu.iz2oii.cercafoto

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.swing.JFileChooser
import javax.swing.UIManager

fun main() {
    Registro.installa()
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    application {
        Window(
            onCloseRequest = ::exitApplication, title = "Cerca Foto",
            state = rememberWindowState(width = 1320.dp, height = 860.dp),
            icon = painterResource("icona.png"),
        ) {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF2568C8), primaryContainer = Color(0xFFD7E6FB), secondaryContainer = Color(0xFFDDE6F3))) {
                // barre di scorrimento ben visibili (quelle predefinite sono sottili e quasi trasparenti)
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.LocalScrollbarStyle provides androidx.compose.foundation.ScrollbarStyle(
                    minimalHeight = 48.dp, thickness = 12.dp, shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp), hoverDurationMillis = 200,
                    unhoverColor = Color(0x99606A78), hoverColor = Color(0xFF2568C8),
                )) {
                    Surface(Modifier.fillMaxSize()) { App(window) }
                }
            }
        }
    }
}

enum class Scheda { CERCA, PERSONE, FILTRI, INDICE }

@Composable
fun App(finestra: java.awt.Window) {
    var scheda by remember { mutableStateOf(if (Impostazioni.cartelle.isEmpty()) Scheda.INDICE else Scheda.CERCA) }
    var visore by remember { mutableStateOf<Pair<List<FotoIdx>, Int>?>(null) }
    var personaAperta by remember { mutableStateOf<Long?>(null) }
    var filtroAperto by remember { mutableStateOf<Long?>(null) }
    val lavoro by Stato.lavoro.collectAsState()
    val messaggio by Stato.messaggio.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(messaggio) { messaggio?.let { snackbar.showSnackbar(it, withDismissAction = true); Stato.messaggio.value = null } }
    LaunchedEffect(Unit) { if (Impostazioni.cartelle.isNotEmpty()) Stato.indicizza() }

    val apri: (List<FotoIdx>, Int) -> Unit = { l, i -> visore = l to i }
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            NavigationRail {
                Spacer(Modifier.height(8.dp))
                NavigationRailItem(scheda == Scheda.CERCA, { scheda = Scheda.CERCA }, { Icon(Icons.Default.Search, null) }, label = { Text("Cerca") })
                NavigationRailItem(scheda == Scheda.PERSONE, { scheda = Scheda.PERSONE; personaAperta = null }, { Icon(Icons.Default.Person, null) }, label = { Text("Persone") })
                NavigationRailItem(scheda == Scheda.FILTRI, { scheda = Scheda.FILTRI; filtroAperto = null }, { Icon(Icons.Default.Star, null) }, label = { Text("Filtri") })
                NavigationRailItem(scheda == Scheda.INDICE, { scheda = Scheda.INDICE }, { Icon(Icons.Default.Settings, null) }, label = { Text("Cartelle") })
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when (scheda) {
                    Scheda.CERCA -> SchermataCerca(apri) { id -> filtroAperto = id; scheda = Scheda.FILTRI }
                    Scheda.FILTRI -> filtroAperto?.let { SchermataFiltro(it, finestra, apri, { filtroAperto = null }) { scheda = Scheda.CERCA } }
                        ?: SchermataFiltri(finestra, { filtroAperto = it }) { scheda = Scheda.CERCA }
                    Scheda.PERSONE -> personaAperta?.let { SchermataPersona(it, apri) { personaAperta = null } } ?: SchermataPersone { personaAperta = it }
                    Scheda.INDICE -> SchermataIndice(finestra)
                }
            }
        }
        visore?.let { (l, i) -> Visore(l, i, apriPersona = { id -> visore = null; scheda = Scheda.PERSONE; personaAperta = id }) { visore = null } }
        lavoro?.let { t ->
            Card(Modifier.align(Alignment.Center)) {
                Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(28.dp)); Spacer(Modifier.width(16.dp)); Text(t) }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

private val SUGGERIMENTI = listOf("Persone", "Gruppi", "Sorrisi", "Bambini", "Donne", "Uomini", "Anziani", "Giovani", "Animali", "Cani", "Gatti", "Cibo", "Mare", "Montagna", "Natura", "Città", "Auto", "Feste", "Documenti", "Capelli biondi", "Rosso", "Blu", "Colorate", "Estate", "Natale")

// ---------------------------------------------------------------- CERCA

@Composable
fun SchermataCerca(apri: (List<FotoIdx>, Int) -> Unit, apriFiltro: (Long) -> Unit) {
    val q by Stato.query.collectAsState()
    val ris by Stato.risultati.collectAsState()
    val persone by Stato.persone.collectAsState()
    val filtri by Stato.filtri.collectAsState()
    val av by Stato.avanzamento.collectAsState()
    var selezione by remember { mutableStateOf(setOf<Long>()) }
    var pannello by remember { mutableStateOf(false) }
    var aggiungi by remember { mutableStateOf(false) }
    var nuovoFiltro by remember { mutableStateOf(false) }
    val filtriUtente by Stato.filtriUtente.collectAsState()
    val filtroAttivo by Stato.filtroAttivo.collectAsState()
    val aggiuntaEsempi by Stato.aggiuntaEsempi.collectAsState()
    val filtroEsempi = filtriUtente.firstOrNull { it.id == aggiuntaEsempi }

    val descr0 by Stato.descrizione.collectAsState()
    val perFile by Stato.perFile.collectAsState()
    val descr = descr0 && !perFile
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
            FilterChip(!descr && !perFile, { Stato.descrizione.value = false; Stato.perFile.value = false }, label = { Text("Parole chiave") })
            if (Clip.disponibile) FilterChip(descr, { Stato.descrizione.value = true; Stato.perFile.value = false }, label = { Text("Descrizione libera") })
            FilterChip(perFile, { Stato.perFile.value = true }, label = { Text("Nome file e cartella") })
            Text(when {
                perFile -> "Parti del nome o del percorso: «IMG_2023», «Vacanze Sardegna», «DSC_00??», «\"Natale 2022\"» (* e ? come jolly)"
                descr -> "Descrivi la foto come la racconteresti: «bambino che soffia le candeline», «tramonto al mare con la barca»"
                else -> "Nomi, persone, oggetti, colori, date: «Mario cane», «donna anziana», «2023 mare»"
            }, style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(q, { Stato.query.value = it }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text(when {
                    perFile -> "Nome del file o della cartella…"
                    descr -> "Descrivi la foto che cerchi…"
                    else -> "Cerca: Mario, donna anziana, maglia rossa, cane, mare, 2023…"
                }) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (q.isNotEmpty()) IconButton({ Stato.query.value = "" }) { Icon(Icons.Default.Close, "Cancella") } })
            Spacer(Modifier.width(8.dp))
            BadgedBox(badge = { if (filtri.attivi > 0) Badge { Text("${filtri.attivi}") } }) {
                OutlinedButton({ pannello = true }) { Icon(Icons.AutoMirrored.Filled.List, null); Spacer(Modifier.width(6.dp)); Text("Filtri") }
            }
        }
        val nVideo by Stato.nVideo.collectAsState()
        val tipo by Stato.tipo.collectAsState()
        if (nVideo > 0) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            FilterChip(tipo == null, { Stato.tipo.value = null }, label = { Text("Foto e video") })
            FilterChip(tipo == "foto", { Stato.tipo.value = "foto" }, label = { Text("Solo foto") })
            FilterChip(tipo == "video", { Stato.tipo.value = "video" }, label = { Text("Solo video ($nVideo)") })
            Text("Nei video la ricerca trova il momento esatto: ▶ indica il minuto.", style = MaterialTheme.typography.bodySmall)
        }
        if (filtroEsempi != null) Card(Modifier.fillMaxWidth().padding(top = 6.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Cerca e seleziona (tieni premuto) altre foto da aggiungere come esempi a «${filtroEsempi.nome}».", Modifier.weight(1f))
                TextButton({ Stato.aggiuntaEsempi.value = null }) { Text("Fine") }
            }
        }
        filtriUtente.firstOrNull { it.id == filtroAttivo }?.let { fa ->
            Row(Modifier.padding(top = 6.dp)) {
                InputChip(true, { Stato.filtroAttivo.value = null }, label = { Text("Filtro: ${fa.nome}") }, trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) })
            }
        }
        if (filtri.attivi > 0) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                items(descriviFiltri(filtri)) { (t, togli) ->
                    InputChip(true, { Stato.filtri.value = togli(Stato.filtri.value) }, label = { Text(t) }, trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) })
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                items(filtriUtente) { fu -> FilterChip(filtroAttivo == fu.id, { Stato.filtroAttivo.value = if (filtroAttivo == fu.id) null else fu.id }, label = { Text("★ " + fu.nome) }) }
                items(persone.filter { it.nome != null && !it.nascosta }.map { it.nome!! } + SUGGERIMENTI) { s ->
                    SuggestionChip({ Stato.query.value = s }, label = { Text(s) })
                }
            }
        }
        if (av.attivo && av.totale > 0) {
            LinearProgressIndicator(progress = { av.fatte / av.totale.toFloat() }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            Text("Indicizzazione: ${av.fatte} di ${av.totale}", style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (selezione.isEmpty()) "${ris.size} foto · tieni premuto su una foto per selezionare · Ctrl+rotellina per lo zoom" else "${selezione.size} selezionate",
                style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            ZoomAnteprime()
            if (selezione.isNotEmpty()) {
                TextButton({ selezione = ris.map { it.id }.toSet() }) { Text("Tutte") }
                TextButton({ aggiungi = true }) { Text("Aggiungi a una persona…") }
                if (filtroEsempi != null) Button({ Stato.correggiFiltro(filtroEsempi.id, selezione, positivi = true); selezione = emptySet() }) { Text("Aggiungi come esempi a «${filtroEsempi.nome}»") }
                else TextButton({ nuovoFiltro = true }, enabled = Clip.disponibile) { Text("Crea filtro da esempi…") }
                TextButton({ selezione = emptySet() }) { Text("Annulla selezione") }
            }
        }
        GrigliaFoto(ris, selezione, onLongClick = { f -> selezione = if (f.id in selezione) selezione - f.id else selezione + f.id }) { i ->
            if (selezione.isNotEmpty()) { val id = ris[i].id; selezione = if (id in selezione) selezione - id else selezione + id } else apri(ris, i)
        }
    }
    if (pannello) PannelloFiltri(filtri, applica = { Stato.filtri.value = it }) { pannello = false }
    if (aggiungi) DialogoAggiungiPersona(selezione.toList(), { aggiungi = false }) { selezione = emptySet() }
    if (nuovoFiltro) DialogoNome("Nome del nuovo filtro (es. Casa al mare, Grigliata, Ortensie)", "Crea", { nuovoFiltro = false }) { nome ->
        val ids = selezione.toList(); selezione = emptySet()
        if (ids.size < 2) Stato.messaggio.value = "Seleziona almeno 2 foto (meglio 5–20)"
        else Stato.creaFiltroDaEsempi(nome, ids) { id -> apriFiltro(id) }
    }
}

// ---------------------------------------------------------------- VISORE

private val formatoData = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.ITALIAN)

fun mostraInEsplora(f: File) {
    runCatching {
        if (System.getProperty("os.name").lowercase().contains("win")) Runtime.getRuntime().exec(arrayOf("explorer.exe", "/select,", f.absolutePath))
        else Desktop.getDesktop().open(f.parentFile)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Visore(lista: List<FotoIdx>, iniziale: Int, apriPersona: (Long) -> Unit, chiudi: () -> Unit) {
    var i by remember { mutableStateOf(iniziale.coerceIn(0, maxOf(0, lista.size - 1))) }
    val tutte by Stato.foto.collectAsState()
    val persone by Stato.persone.collectAsState()
    val f0 = lista.getOrNull(i) ?: run { chiudi(); return }
    // nei video si può passare da un momento all'altro dello stesso filmato
    var momento by remember(f0.id) { mutableStateOf<Long?>(null) }
    val f = momento?.let { m -> tutte.firstOrNull { it.id == m } } ?: tutte.firstOrNull { it.id == f0.id } ?: f0
    val trovati = f0.momenti.toSet()
    val momentiVideo = remember(tutte, f.video) { if (f.video == null) emptyList() else tutte.filter { it.video == f.video }.sortedBy { it.tempo } }
    var img by remember(f.id) { mutableStateOf<ImageBitmap?>(null) }
    var dettagli by remember(f.id) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var volti by remember(f.id) { mutableStateOf<List<VoltoInfo>>(emptyList()) }
    var voltoScelto by remember { mutableStateOf<VoltoInfo?>(null) }
    var modifica by remember { mutableStateOf(false) }
    var aggiungi by remember { mutableStateOf(false) }
    val zoom = remember(f.id) { ZoomStato() }
    var lente by remember { mutableStateOf(false) }
    var reg by remember(f.id) { mutableStateOf(Regolazioni()) }
    var dim by remember(f.id) { mutableStateOf<Pair<Int, Int>?>(null) }
    var orient by remember(f.id) { mutableStateOf(1) }
    var messaggio by remember { mutableStateOf<String?>(null) }
    var selezZona by remember { mutableStateOf(false) }
    var metadati by remember { mutableStateOf(false) }
    var zonaScelta by remember(f.id) { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(f.id) {
        img = withContext(Dispatchers.IO) { runCatching { Immagini.leggi(f.file, 2400)!!.toComposeImageBitmap() }.getOrNull() }
        withContext(Dispatchers.IO) { dim = Immagini.dimensioni(f.file); orient = Immagini.orientamento(f.file) }
        dettagli = withContext(Dispatchers.IO) {
            val file = f.fileVideo ?: f.file
            buildList {
                add("File" to file.absolutePath)
                if (f.isVideo) add("Video" to "momento ${tempoVideo(f.tempo)} di ${tempoVideo(f.durata)}")
                if (file.exists()) add("Dimensione" to "%.1f MB".format(Locale.ITALIAN, file.length() / 1e6)) else add("Stato" to "file non raggiungibile (unità scollegata?)")
                if (!f.isVideo) addAll(Immagini.exif(file))
            }
        }
    }
    LaunchedEffect(f.id, f.persone) { volti = withContext(Dispatchers.IO) { Db.voltiFoto(f.id) } }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Row(Modifier.fillMaxSize().background(Color(0xFF111111)).focusRequester(focus).focusable().onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (e.key) {
            Key.DirectionRight -> { if (zoom.ingrandita) zoom.applica(1f, androidx.compose.ui.geometry.Offset(-120f, 0f)) else if (i < lista.size - 1) i++; true }
            Key.DirectionLeft -> { if (zoom.ingrandita) zoom.applica(1f, androidx.compose.ui.geometry.Offset(120f, 0f)) else if (i > 0) i--; true }
            Key.DirectionUp -> { zoom.applica(1f, androidx.compose.ui.geometry.Offset(0f, 120f)); true }
            Key.DirectionDown -> { zoom.applica(1f, androidx.compose.ui.geometry.Offset(0f, -120f)); true }
            Key.PageDown -> { if (i < lista.size - 1) i++; true }
            Key.PageUp -> { if (i > 0) i--; true }
            Key.Plus, Key.NumPadAdd, Key.Equals -> { zoom.applica(1.4f); true }
            Key.Minus, Key.NumPadSubtract -> { zoom.applica(1 / 1.4f); true }
            Key.Zero, Key.NumPad0 -> { zoom.azzera(); true }
            Key.L -> { lente = !lente; true }
            Key.Z -> { if (Clip.disponibile) selezZona = !selezZona; true }
            Key.Escape -> { if (lente) lente = false else if (zoom.ingrandita) zoom.azzera() else chiudi(); true }
            else -> false
        }
    }) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (img == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            val o = orient; val file = f.file
            VistaZoom(
                img, dim?.first ?: 0, dim?.second ?: 0, zoom, Modifier.fillMaxSize().padding(8.dp), reg.filtro(), lente,
                dettaglio = { r, p -> Immagini.zona(file, r.left, r.top, r.right, r.bottom, p, o)?.toComposeImageBitmap() },
                selezione = if (selezZona) { r -> zonaScelta = r; selezZona = false } else null,
            )
            Row(Modifier.align(Alignment.TopStart).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(chiudi) { Icon(Icons.Default.Close, "Chiudi (Esc)", tint = Color.White) }
                Text("${i + 1} / ${lista.size}", color = Color.White)
                Spacer(Modifier.width(12.dp))
                FilterChip(lente, { lente = !lente }, label = { Text("Lente (L)", color = Color.White) },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = Color.White) })
                if (Clip.disponibile) {
                    Spacer(Modifier.width(6.dp))
                    FilterChip(selezZona, { selezZona = !selezZona }, label = { Text(if (selezZona) "Trascina attorno al dettaglio…" else "Seleziona zona (Z)", color = Color.White) })
                }
                Spacer(Modifier.width(6.dp))
                if (zoom.ingrandita) AssistChip({ zoom.azzera() }, label = { Text("Adatta (0)", color = Color.White) })
                else Text("Rotellina o doppio clic per ingrandire, trascina per spostarti", color = Color(0xFFBBBBBB), style = MaterialTheme.typography.bodySmall)
            }
            messaggio?.let { m ->
                LaunchedEffect(m) { if (!m.endsWith("…")) { kotlinx.coroutines.delay(6000); messaggio = null } }
                Card(Modifier.align(Alignment.BottomCenter).padding(16.dp)) { Text(m, Modifier.padding(12.dp)) }
            }
            if (i > 0) IconButton({ i-- }, Modifier.align(Alignment.CenterStart)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Precedente", tint = Color.White) }
            if (i < lista.size - 1) IconButton({ i++ }, Modifier.align(Alignment.CenterEnd)) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Successiva", tint = Color.White) }
        }
        val scorriPannello = rememberScrollState()
        Box(Modifier.width(380.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxSize().verticalScroll(scorriPannello).padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 22.dp)) {
            Text(formatoData.format(Date(f.data)), fontWeight = FontWeight.Bold)
            Text(f.nome, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
            for ((k, v) in dettagli) Text("$k: $v", style = MaterialTheme.typography.bodySmall)
            // luogo (dalle coordinate, senza internet) e collegamenti ai metadati
            if (f.luogo != 0) Luoghi.descrizione(f.luogo)?.let { Text("Luogo: $it", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold) }
            Row {
                if (f.lat != null && f.lon != null) TextButton({
                    runCatching { Desktop.getDesktop().browse(java.net.URI("https://www.openstreetmap.org/?mlat=${f.lat}&mlon=${f.lon}#map=15/${f.lat}/${f.lon}")) }
                }) { Text("Apri sulla mappa") }
                TextButton({ metadati = true }) { Text("Metadati completi…") }
            }
            val fv = f.fileVideo
            if (fv != null) {
                Button({ Video.riproduci(fv, f.tempo) }, Modifier.padding(top = 6.dp)) { Text("▶ Riproduci da ${tempoVideo(f.tempo)}") }
                Text("Momenti del video" + if (trovati.size > 1) " (in evidenza quelli trovati dalla ricerca)" else "",
                    fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                    for (m in momentiVideo) key(m.id) {
                        val evid = m.id in trovati; val attuale = m.id == f.id
                        Column(Modifier.width(84.dp).clickable { momento = m.id }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Miniatura(m, Modifier.size(80.dp, 60.dp).then(
                                if (attuale) Modifier.border(3.dp, MaterialTheme.colorScheme.primary)
                                else if (evid) Modifier.border(2.dp, Color(0xFFFFB300)) else Modifier))
                            Text(tempoVideo(m.tempo), style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (attuale || evid) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
                Text("Clic su un momento per vederlo; il pulsante lo riproduce da lì (con VLC se installato, altrimenti con il lettore incluso).",
                    style = MaterialTheme.typography.bodySmall)
            }
            Row {
                TextButton({ runCatching { Desktop.getDesktop().open(fv ?: f.file) } }) { Text(if (fv != null) "Apri video" else "Apri") }
                TextButton({ mostraInEsplora(fv ?: f.file) }) { Text("Mostra nella cartella") }
            }
            if (volti.isNotEmpty()) {
                Text("Persone (clic per vedere o cambiare il gruppo, ✋ = aggiunta a mano)", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                    for (v in volti) key(v.id) {
                        val p = persone.firstOrNull { it.id == v.persona }
                        Column(Modifier.width(76.dp).clickable { voltoScelto = v }, horizontalAlignment = Alignment.CenterHorizontally) {
                            if (v.manuale && p != null) VoltoMini(p, 60.dp) else VoltoMini(v.id, 60.dp)
                            Text((if (v.manuale) "✋ " else "") + (p?.nome ?: if (p != null) "senza nome" else "nessun gruppo"),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            for (a in f.attr) Text("• " + descriviVolto(a, persone), style = MaterialTheme.typography.bodySmall)
            TextButton({ aggiungi = true }) { Text("Aggiungi a una persona…") }
            if (f.colori.isNotEmpty()) Text("Colori: " + f.colori.entries.sortedByDescending { it.value }.take(4).joinToString(", ") { "${it.key} ${it.value}%" }, style = MaterialTheme.typography.bodySmall)
            val filtriU by Stato.filtriUtente.collectAsState()
            if (filtriU.isNotEmpty() && Clip.disponibile) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Filtri personalizzati", fontWeight = FontWeight.Bold)
                Text(if (f.isVideo) "Insegna a un filtro usando proprio questo momento del video (${tempoVideo(f.tempo)})."
                    else "Insegna a un filtro usando questa foto.", style = MaterialTheme.typography.bodySmall)
                Text("Per un dettaglio piccolo (un fiore, un anello, un logo) usa «Seleziona zona» in alto e trascina attorno ad esso.",
                    style = MaterialTheme.typography.bodySmall)
                Row {
                    for ((giusto, testo) in listOf(true to "È un esempio di…", false to "Non è…")) {
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            TextButton({ menu = true }) { Text(testo) }
                            DropdownMenu(menu, { menu = false }) {
                                for (x in filtriU) DropdownMenuItem({ Text(x.nome) }, { menu = false; Stato.correggiFiltro(x.id, listOf(f.id), positivi = giusto) })
                            }
                        }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            PannelloRegolazioni(
                reg, { reg = it },
                auto = { reg = if (reg.auto != null) reg.copy(auto = null) else reg.copy(auto = img?.let { Regolazioni.livelliAuto(it) }) },
                salva = {
                    val r0 = reg; val sorgente = f.file
                    val cartellaDest = f.fileVideo?.parentFile ?: sorgente.parentFile
                    val nomeBase = f.fileVideo?.let { it.nameWithoutExtension + "_" + tempoVideo(f.tempo).replace(':', '-') } ?: sorgente.nameWithoutExtension
                    scope.launch {
                        messaggio = "Salvataggio in corso…"
                        messaggio = withContext(Dispatchers.IO) {
                            runCatching {
                                val b = Immagini.intera(sorgente) ?: error("impossibile leggere la foto")
                                val m = r0.matrice()
                                val riga = IntArray(b.width * 64)
                                var y = 0
                                while (y < b.height) {
                                    val n = minOf(64, b.height - y)
                                    b.getRGB(0, y, b.width, n, riga, 0, b.width)
                                    Regolazioni.applica(riga, m, 0, b.width * n)
                                    b.setRGB(0, y, b.width, n, riga, 0, b.width)
                                    y += n
                                }
                                var dest = File(cartellaDest, nomeBase + "_modificata.jpg")
                                var k = 2
                                while (dest.exists()) dest = File(cartellaDest, nomeBase + "_modificata_${k++}.jpg")
                                dest.writeBytes(Immagini.jpeg(b, 0.95f))
                                "Copia salvata: ${dest.absolutePath} (sarà indicizzata al prossimo aggiornamento)"
                            }.getOrElse { "Errore nel salvataggio: ${it.message}" }
                        }
                    }
                },
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            if (f.etichette.isNotEmpty()) Text("Contiene (stima): " + f.etichette.entries.sortedByDescending { it.value }.joinToString(", ") { Dizionario.italiano(it.key) }, style = MaterialTheme.typography.bodySmall)
            Text("Le tue etichette", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            Text(if (f.manuali.isEmpty()) "Nessuna" else f.manuali.joinToString(", "))
            TextButton({ modifica = true }) { Text("Modifica etichette") }
            TextButton({ Stato.query.value = ""; Stato.filtri.value = Filtri(album = f.album); chiudi() }) { Text("Altre foto di questa cartella") }
        }
        // la barra va disegnata sopra il contenuto, altrimenti non si può trascinare
        androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(scorriPannello),
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp))
        }
    }
    voltoScelto?.let { v -> DialogoVolto(v, persone, { voltoScelto = null }) { id -> voltoScelto = null; apriPersona(id) } }
    zonaScelta?.let { z -> DialogoZona(f, img, z) { zonaScelta = null } }
    if (metadati) DialogoMetadati(f) { metadati = false }
    if (aggiungi) DialogoAggiungiPersona(listOf(f.id), { aggiungi = false }) {}
    if (modifica) DialogoEtichette(f) { modifica = false }
}

/** Tutti i metadati del file e modifica dei principali (JPEG) */
@Composable
fun DialogoMetadati(f: FotoIdx, chiudi: () -> Unit) {
    val file = f.fileVideo ?: File(f.percorso)
    var gruppi by remember { mutableStateOf<List<Pair<String, List<Pair<String, String>>>>?>(null) }
    var m by remember { mutableStateOf(Metadati.Modificabili()) }
    var originali by remember { mutableStateOf(Metadati.Modificabili()) }
    var errore by remember { mutableStateOf<String?>(null) }
    var salvo by remember { mutableStateOf(false) }
    val modificabile = !f.isVideo && Metadati.modificabile(file)
    val scope = rememberCoroutineScope()
    LaunchedEffect(file) {
        withContext(Dispatchers.IO) {
            gruppi = Immagini.metadatiCompleti(file)
            if (modificabile) Metadati.leggi(file).let { m = it; originali = it }
        }
    }
    val scorri = rememberScrollState()
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Metadati — ${file.name}") },
        text = {
            Box(Modifier.width(720.dp).height(560.dp)) {
                Column(Modifier.fillMaxSize().verticalScroll(scorri).padding(end = 14.dp)) {
                    if (modificabile) {
                        Text("Modifica", fontWeight = FontWeight.Bold)
                        Text("Si salva nel file stesso, senza ricomprimere la foto. Lascia vuoto un campo per toglierlo.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(m.data, { m = m.copy(data = it) }, label = { Text("Data e ora di scatto (aaaa-mm-gg hh:mm:ss)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(m.lat, { m = m.copy(lat = it) }, label = { Text("Latitudine") }, singleLine = true, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(6.dp))
                            OutlinedTextField(m.lon, { m = m.copy(lon = it) }, label = { Text("Longitudine") }, singleLine = true, modifier = Modifier.weight(1f))
                            TextButton({ m = m.copy(lat = "", lon = "") }) { Text("Togli posizione") }
                        }
                        m.lat.replace(',', '.').toDoubleOrNull()?.let { la -> m.lon.replace(',', '.').toDoubleOrNull()?.let { lo ->
                            Luoghi.descrizione(Luoghi.vicino(la, lo))?.let { Text("→ $it", style = MaterialTheme.typography.bodySmall) } } }
                        OutlinedTextField(m.descrizione, { m = m.copy(descrizione = it) }, label = { Text("Descrizione") }, modifier = Modifier.fillMaxWidth())
                        Row {
                            OutlinedTextField(m.autore, { m = m.copy(autore = it) }, label = { Text("Autore") }, singleLine = true, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(6.dp))
                            OutlinedTextField(m.copyright, { m = m.copy(copyright = it) }, label = { Text("Copyright") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        errore?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Button({
                            errore = Metadati.verifica(m)
                            if (errore == null) { salvo = true; scope.launch {
                                errore = withContext(Dispatchers.IO) { runCatching { Stato.salvaMetadati(f, file, m) }.exceptionOrNull()?.let { "Non salvato: ${it.message}" } }
                                salvo = false
                                if (errore == null) chiudi()
                            } }
                        }, enabled = !salvo && m != originali, modifier = Modifier.padding(vertical = 6.dp)) { Text(if (salvo) "Salvo…" else "Salva nel file") }
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    } else if (!f.isVideo) Text("La modifica è disponibile per i file JPEG scrivibili.", style = MaterialTheme.typography.bodySmall)
                    val g = gruppi
                    if (g == null) CircularProgressIndicator()
                    else if (g.isEmpty()) Text("Nessun metadato leggibile.")
                    else androidx.compose.foundation.text.selection.SelectionContainer {
                        Column {
                            for ((nome, tag) in g) {
                                Text(nome, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                                for ((k, v) in tag) Row {
                                    Text(k, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(230.dp))
                                    Text(v, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(scorri), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        },
        confirmButton = { TextButton(chiudi) { Text("Chiudi") } },
    )
}

/** Zona scelta nel visore: esempio giusto/sbagliato di un filtro, o nuovo filtro */
@Composable
fun DialogoZona(f: FotoIdx, img: ImageBitmap?, z: androidx.compose.ui.geometry.Rect, chiudi: () -> Unit) {
    val filtri by Stato.filtriUtente.collectAsState()
    var nome by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Zona selezionata") },
        text = {
            Column(Modifier.width(460.dp)) {
                if (img != null) androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(200.dp)) {
                    val sx = (z.left * img.width).toInt(); val sy = (z.top * img.height).toInt()
                    val sw = ((z.right - z.left) * img.width).toInt().coerceAtLeast(1); val sh = ((z.bottom - z.top) * img.height).toInt().coerceAtLeast(1)
                    val k = minOf(size.width / sw, size.height / sh)
                    val dw = (sw * k).toInt(); val dh = (sh * k).toInt()
                    drawImage(img, androidx.compose.ui.unit.IntOffset(sx, sy), androidx.compose.ui.unit.IntSize(sw, sh),
                        androidx.compose.ui.unit.IntOffset(((size.width - dw) / 2).toInt(), ((size.height - dh) / 2).toInt()), androidx.compose.ui.unit.IntSize(dw, dh))
                }
                Text("Insegna a un filtro questo dettaglio: il filtro lo cercherà anche quando è piccolo in un angolo della foto.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
                if (nome != null) {
                    OutlinedTextField(nome!!, { nome = it }, singleLine = true, label = { Text("Nome del nuovo filtro (es. Ortensie, Fede nuziale)") }, modifier = Modifier.fillMaxWidth())
                } else {
                    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                        for (x in filtri) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(x.nome, Modifier.weight(1f))
                            TextButton({ Stato.esempioZona(f, z.left, z.top, z.right, z.bottom, x.id, true); chiudi() }) { Text("È questo") }
                            TextButton({ Stato.esempioZona(f, z.left, z.top, z.right, z.bottom, x.id, false); chiudi() }) { Text("Non è questo") }
                        }
                    }
                    TextButton({ nome = "" }) { Text("+ Nuovo filtro da questa zona") }
                }
            }
        },
        confirmButton = {
            if (nome != null) TextButton({ if (nome!!.isNotBlank()) { Stato.esempioZona(f, z.left, z.top, z.right, z.bottom, null, true, nome); chiudi() } }) { Text("Crea") }
        },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DialogoEtichette(f: FotoIdx, chiudi: () -> Unit) {
    var manuali by remember(f.id) { mutableStateOf(f.manuali) }
    var nuova by remember { mutableStateOf("") }
    fun aggiungi() { val t = nuova.trim(); if (t.isNotEmpty() && t !in manuali) manuali = manuali + t; nuova = "" }
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Etichette della foto") },
        text = {
            Column(Modifier.width(420.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(nuova, { nuova = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("es. Sardegna 2023") })
                    TextButton(::aggiungi) { Text("Aggiungi") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in manuali) InputChip(true, { manuali = manuali - m }, label = { Text(m) }, trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) })
                }
            }
        },
        confirmButton = { TextButton({ aggiungi(); Stato.salvaEtichette(f.id, manuali, f.rimosse); chiudi() }) { Text("Salva") } },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } },
    )
}

// ---------------------------------------------------------------- PERSONE

fun profiliPersone(foto: List<FotoIdx>): Map<Long, VoltoAttr> {
    val per = HashMap<Long, MutableList<VoltoAttr>>()
    for (f in foto) for (a in f.attr) if (a.persona > 0) per.getOrPut(a.persona) { mutableListOf() }.add(a)
    return per.mapValues { (id, l) ->
        val buoni = l.filter { it.affidabile }.ifEmpty { l }
        VoltoAttr(id, buoni.map { it.eta }.sorted()[buoni.size / 2], buoni.map { it.maschio }.average().toFloat(),
            l.mapNotNull { it.capelli }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key, null, buoni.maxOf { it.area })
    }
}

/** Stato dell'elenco Persone che resta quando si apre una persona e si torna indietro (posizione, ricerca, filtri) */
object VistaPersone {
    val griglia = androidx.compose.foundation.lazy.grid.LazyGridState()
    var cerca by mutableStateOf("")
    var conNome by mutableStateOf<Boolean?>(null)
    var tutte by mutableStateOf(false)
    var filtri by mutableStateOf(Filtri())
    var ordine by mutableStateOf(Impostazioni.ordinePersone)
    /** filtro per gruppo: null = tutti, "" = senza gruppo */
    var cerchia by mutableStateOf<String?>(null)
    var divise by mutableStateOf(false)
}

val ORDINI_PERSONE = listOf(
    "predefinito" to "Con nome prima", "foto" to "Più foto", "pochefoto" to "Meno foto", "nome" to "Nome A–Z", "nomez" to "Nome Z–A",
    "recenti" to "Foto più recente", "vecchie" to "Foto più vecchia", "giovani" to "Più giovani", "anziani" to "Più anziani",
)

fun ordinaPersone(l: List<Persona>, ordine: String, foto: List<FotoIdx>, profili: Map<Long, VoltoAttr>): List<Persona> {
    fun nome(p: Persona) = p.nome?.let { Testo.normalizza(it) }
    return when (ordine) {
        "foto" -> l.sortedByDescending { it.foto }
        "pochefoto" -> l.sortedBy { it.foto }
        "nome" -> l.sortedWith(compareBy<Persona> { it.nome == null }.thenBy { nome(it) }.thenByDescending { it.foto })
        "nomez" -> l.sortedWith(compareBy<Persona> { it.nome == null }.thenByDescending { nome(it) }.thenByDescending { it.foto })
        "recenti", "vecchie" -> {
            val ultima = HashMap<Long, Long>(); val prima = HashMap<Long, Long>()
            for (f in foto) if (f.data > 0) for (p in f.persone) {
                if (f.data > (ultima[p] ?: Long.MIN_VALUE)) ultima[p] = f.data
                if (f.data < (prima[p] ?: Long.MAX_VALUE)) prima[p] = f.data
            }
            if (ordine == "recenti") l.sortedByDescending { ultima[it.id] ?: 0L } else l.sortedBy { prima[it.id] ?: Long.MAX_VALUE }
        }
        "giovani" -> l.sortedBy { profili[it.id]?.eta ?: 999f }
        "anziani" -> l.sortedByDescending { profili[it.id]?.eta ?: -1f }
        else -> l   // già con nome prima, poi più foto
    }
}

@Composable
fun SchermataPersone(apri: (Long) -> Unit) {
    val persone by Stato.persone.collectAsState()
    val foto by Stato.foto.collectAsState()
    val av by Stato.avanzamento.collectAsState()
    val v = VistaPersone
    val cerca = v.cerca; val conNome = v.conNome; val tutte = v.tutte; val filtri = v.filtri
    var pannello by remember { mutableStateOf(false) }
    var riorganizza by remember { mutableStateOf(false) }
    var fuoriGruppi by remember { mutableStateOf(false) }
    var menuOrdine by remember { mutableStateOf(false) }
    val profili = remember(foto) { profiliPersone(foto) }
    val q = Testo.normalizza(cerca)
    val cerchia = v.cerchia
    val cerchie = remember(persone) { persone.flatMap { it.cerchie }.groupingBy { it }.eachCount().toSortedMap(String.CASE_INSENSITIVE_ORDER) }
    var menuCerchie by remember { mutableStateOf(false) }
    var gestisci by remember { mutableStateOf(false) }
    val visibili = remember(persone, foto, cerca, conNome, tutte, filtri, v.ordine, profili, cerchia) {
        ordinaPersone(persone.filter { tutte || (!it.nascosta && (it.nome != null || it.foto >= 2)) }
            .filter { cerchia == null || (if (cerchia.isEmpty()) it.cerchie.isEmpty() else cerchia in it.cerchie) }
            .filter { q.isEmpty() || it.nome?.let { n -> Testo.normalizza(n).contains(q) } == true || it.social.any { s -> Testo.normalizza(s).contains(q) } }
            .filter { conNome == null || (it.nome != null) == conNome }
            .filter { p -> filtri.attivi == 0 || profili[p.id]?.let { filtri.okVolto(it) } == true }, v.ordine, foto, profili)
    }
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Persone", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            OutlinedButton({ riorganizza = true }) { Text("Sensibilità volti e riorganizza…") }
            OutlinedButton({ fuoriGruppi = true }) { Text("Volti fuori dai gruppi") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            OutlinedTextField(cerca, { v.cerca = it }, Modifier.width(320.dp), singleLine = true, placeholder = { Text("Cerca un nome") }, leadingIcon = { Icon(Icons.Default.Search, null) })
            Box {
                FilterChip(cerchia != null || v.divise, { menuCerchie = true },
                    label = { Text(when { cerchia == null && v.divise -> "Divise per gruppo"; cerchia == null -> "Gruppo: tutti"; cerchia.isEmpty() -> "Senza gruppo"; else -> "Gruppo: $cerchia" }) })
                DropdownMenu(menuCerchie, { menuCerchie = false }) {
                    DropdownMenuItem({ Text("Tutte, in un unico elenco") }, { v.cerchia = null; v.divise = false; menuCerchie = false })
                    DropdownMenuItem({ Text("Tutte, divise per gruppo") }, { v.cerchia = null; v.divise = true; menuCerchie = false })
                    HorizontalDivider()
                    for ((c, n) in cerchie) DropdownMenuItem({ Text("$c ($n)") }, { v.cerchia = c; v.divise = false; menuCerchie = false })
                    DropdownMenuItem({ Text("Senza gruppo") }, { v.cerchia = ""; v.divise = false; menuCerchie = false })
                    HorizontalDivider()
                    DropdownMenuItem({ Text("Gestisci gruppi…") }, { gestisci = true; menuCerchie = false })
                }
            }
            if (cerchia != null || v.divise) IconButton({ v.cerchia = null; v.divise = false }) { Icon(Icons.Default.Close, "Togli gruppo") }
            FilterChip(conNome == false, { v.conNome = if (conNome == false) null else false }, label = { Text("Senza nome") })
            FilterChip(conNome == true, { v.conNome = if (conNome == true) null else true }, label = { Text("Con nome") })
            FilterChip(filtri.attivi > 0, { pannello = true }, label = { Text(if (filtri.attivi > 0) descriviFiltri(filtri).joinToString(", ") { it.first } else "Sesso, età, capelli…") })
            if (filtri.attivi > 0) IconButton({ v.filtri = Filtri() }) { Icon(Icons.Default.Close, "Togli filtri") }
            FilterChip(tutte, { v.tutte = !tutte }, label = { Text("Anche volti singoli e nascosti") })
            Box {
                OutlinedButton({ menuOrdine = true }) { Text("Ordina: " + (ORDINI_PERSONE.firstOrNull { it.first == v.ordine }?.second ?: "")) }
                DropdownMenu(menuOrdine, { menuOrdine = false }) {
                    for ((k, n) in ORDINI_PERSONE) DropdownMenuItem({ Text(n) }, {
                        v.ordine = k; Impostazioni.ordinePersone = k; menuOrdine = false
                        kotlinx.coroutines.MainScope().launch { v.griglia.scrollToItem(0) }
                    })
                }
            }
        }
        Text("${visibili.size} gruppi" + if (av.attivo && av.fase == "volti") " · sto raggruppando i volti…" else "", style = MaterialTheme.typography.labelLarge)
        val statoGriglia = v.griglia
        Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Adaptive(130.dp), Modifier.fillMaxSize().padding(end = 12.dp), state = statoGriglia, contentPadding = PaddingValues(8.dp)) {
            val scheda: @Composable (Persona) -> Unit = { p ->
                Column(Modifier.padding(6.dp).clickable { apri(p.id) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    VoltoMini(p, 100.dp)
                    Text(p.nome ?: "Senza nome", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (p.nome != null) FontWeight.Bold else FontWeight.Normal)
                    Text("${p.foto} foto" + if (p.nascosta) " · nascosta" else "", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (v.divise && cerchia == null) {
                val sezioni = cerchie.keys.map { c -> c to visibili.filter { c in it.cerchie } } + ("Senza gruppo" to visibili.filter { it.cerchie.isEmpty() })
                for ((c, l) in sezioni) if (l.isNotEmpty()) {
                    item(key = "titolo|$c", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Text("$c · ${l.size}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp, 14.dp, 8.dp, 2.dp))
                    }
                    items(l, key = { "$c|${it.id}" }) { scheda(it) }
                }
            } else items(visibili, key = { it.id }) { scheda(it) }
        }
        androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(statoGriglia), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
    if (pannello) PannelloFiltri(filtri, conCartelle = false, applica = { v.filtri = it }) { pannello = false }
    if (riorganizza) DialogoRiorganizza { riorganizza = false }
    if (fuoriGruppi) DialogoFuoriGruppi { fuoriGruppi = false }
    if (gestisci) DialogoGestisciCerchie(persone, cerchie) { gestisci = false }
}

/** "Controlla aggiornamenti": l'unico punto in cui l'app usa internet, solo su richiesta */
@Composable
fun PannelloAggiornamenti() {
    var esito by remember { mutableStateOf<Aggiornamenti.Esito?>(null) }
    var inCorso by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
        OutlinedButton({ inCorso = true; scope.launch { esito = withContext(Dispatchers.IO) { Aggiornamenti.controlla() }; inCorso = false } }, enabled = !inCorso) {
            Text(if (inCorso) "Controllo…" else "Controlla aggiornamenti")
        }
        Spacer(Modifier.width(10.dp))
        val e = esito
        when {
            e == null -> Text("Usa internet solo quando premi il pulsante, per chiedere a GitHub il numero dell'ultima versione: non invia foto né dati.",
                style = MaterialTheme.typography.bodySmall)
            e.errore != null -> Text(e.errore, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            e.nuova -> {
                Text("È disponibile la versione ${e.ultima} (hai ${Aggiornamenti.attuale ?: "?"}).", fontWeight = FontWeight.Bold)
                TextButton({ runCatching { Desktop.getDesktop().browse(java.net.URI(e.pagina)) } }) { Text("Apri la pagina di download") }
            }
            else -> Text("Hai già l'ultima versione (${e.ultima}).", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Cursore della sensibilità con cui i volti vengono raggruppati (usato in Persone e in Cartelle) */
@Composable
fun CursoreSensibilitaVolti(soglia: Float, cambia: (Float) -> Unit) {
    Text("Sensibilità del riconoscimento volti: ${"%.2f".format(Locale.ITALIAN, soglia)} (normale 0,50)", fontWeight = FontWeight.Bold)
    Slider(soglia, cambia, valueRange = 0.35f..0.75f, steps = 7)
    Row { Text("Permissivo: unisce di più", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)); Text("Severo: separa di più", style = MaterialTheme.typography.bodySmall) }
}

@Composable
fun DialogoRiorganizza(chiudi: () -> Unit) {
    var soglia by remember { mutableFloatStateOf(Impostazioni.soglia) }
    val av by Stato.avanzamento.collectAsState()
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Sensibilità volti e riorganizzazione") },
        text = {
            Column(Modifier.width(480.dp)) {
                Text("Vale per i volti senza nome: le persone con nome e i volti tolti a mano non vengono toccati.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                CursoreSensibilitaVolti(soglia) { soglia = it }
                Spacer(Modifier.height(12.dp))
                if (av.attivo) {
                    Text("Analisi in corso: la sensibilità scelta verrà usata quando i volti verranno raggruppati, alla fine dell'analisi.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    Button({ Impostazioni.soglia = soglia; chiudi() }) { Text("Salva la sensibilità") }
                } else {
                    Button({ Impostazioni.soglia = soglia; Stato.ricalcolaGruppi(); chiudi() }) { Text("Riorganizza ora (veloce)") }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton({ Impostazioni.soglia = soglia; Stato.indicizza(rianalisiVolti = true); chiudi() }) { Text("Rianalizza in alta risoluzione (lenta)") }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(chiudi) { Text("Chiudi") } },
    )
}

@Composable
fun SchermataPersona(id: Long, apriFoto: (List<FotoIdx>, Int) -> Unit, indietro: () -> Unit) {
    val persone by Stato.persone.collectAsState()
    val foto by Stato.foto.collectAsState()
    val p = persone.firstOrNull { it.id == id }
    if (p == null) { LaunchedEffect(Unit) { indietro() }; return }
    val sue = remember(foto, id) { Stato.comprimiVideo(foto.filter { id in it.persone }) }
    var sel by remember(id) { mutableStateOf(setOf<Long>()) }
    fun tutteSel() = Stato.espandi(sel, sue)
    var rinomina by remember { mutableStateOf(false) }
    var nascita by remember { mutableStateOf(false) }
    var unisci by remember { mutableStateOf(false) }
    var sposta by remember { mutableStateOf(false) }
    var nuova by remember { mutableStateOf(false) }
    var simili by remember(id, persone.size) { mutableStateOf<Map<Long, Float>>(emptyMap()) }
    LaunchedEffect(id, persone.size) { simili = withContext(Dispatchers.IO) { Stato.somiglianze(id) } }
    var daUnire by remember { mutableStateOf<Persona?>(null) }
    var unisciIn by remember { mutableStateOf<Persona?>(null) }
    val candidati = persone.filter { it.id != id && it.nome == null && (simili[it.id] ?: 0f) >= 0.45f }.sortedByDescending { simili[it.id] }.take(14)

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(indietro) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") }
            VoltoMini(p, 56.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(p.nome ?: "Senza nome", style = MaterialTheme.typography.titleLarge)
                Text("${sue.size} foto", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton({ rinomina = true }) { Text(if (p.nome == null) "Dai un nome" else "Rinomina") }
            Spacer(Modifier.width(6.dp))
            OutlinedButton({ nascita = true }) { Text(p.nascita?.let { "Nato/a: $it" } ?: "Data di nascita…") }
            Spacer(Modifier.width(6.dp))
            // un clic cambia: automatico → uomo → donna → automatico
            OutlinedButton({ Stato.impostaSesso(p.id, when (p.sesso) { null -> 1f; 1f -> 0f; else -> null }) }) {
                Text("Sesso: " + when (p.sesso) { null -> "automatico"; 1f -> "uomo"; else -> "donna" })
            }
            Spacer(Modifier.width(6.dp))
            var dialogoCerchie by remember { mutableStateOf(false) }
            OutlinedButton({ dialogoCerchie = true }) { Text(if (p.cerchie.isEmpty()) "Gruppi…" else "Gruppi: " + p.cerchie.joinToString(", "), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (dialogoCerchie) DialogoCerchiePersona(p) { dialogoCerchie = false }
            Spacer(Modifier.width(6.dp))
            var dialogoSocial by remember { mutableStateOf(false) }
            OutlinedButton({ dialogoSocial = true }) { Text(if (p.social.isEmpty()) "Social…" else "Social (${p.social.size})") }
            if (dialogoSocial) DialogoSocial(p.nome, p.social, { dialogoSocial = false }) { Stato.impostaSocial(p.id, it) }
            for (s in p.social) { Spacer(Modifier.width(6.dp)); AssistChip({ indirizzoSocial(s)?.let { u -> runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(u)) } } }, label = { Text(s, maxLines = 1) }) }
            Spacer(Modifier.width(6.dp))
            OutlinedButton({ unisci = true }) { Text("Unisci a…") }
            Spacer(Modifier.width(6.dp))
            OutlinedButton({ Stato.nascondi(p.id, !p.nascosta) }) { Text(if (p.nascosta) "Mostra" else "Nascondi") }
        }
        var revisione by remember { mutableStateOf<Boolean?>(null) }   // false = proposte, true = verifica
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ revisione = false }) { Text("Trova altre foto di ${p.nome ?: "questa persona"}") }
            OutlinedButton({ revisione = true }) { Text("Verifica le foto di ${p.nome ?: "questa persona"}") }
        }
        revisione?.let { v -> DialogoRevisione(p, v) { revisione = null } }
        if (candidati.isNotEmpty()) {
            Text("Potrebbe essere anche… (clic per unire)", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(candidati, key = { it.id }) { o ->
                    Column(Modifier.width(80.dp).clickable { daUnire = o }, horizontalAlignment = Alignment.CenterHorizontally) {
                        VoltoMini(o, 60.dp); Text("${((simili[o.id] ?: 0f) * 100).toInt()}% · ${o.foto}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (sel.isEmpty()) "Tieni premuto su una foto sbagliata per selezionarla" else "${sel.size} selezionate", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            ZoomAnteprime()
            if (sel.isNotEmpty()) {
                TextButton({ sel = sue.map { it.id }.toSet() }) { Text("Tutte") }
                if (sel.size == 1) TextButton({ Stato.copertinaDaFoto(id, sel.first()); sel = emptySet() }) { Text("Usa come foto della persona") }
                TextButton({ Stato.escludiFoto(tutteSel(), id); sel = emptySet() }) { Text("Togli") }
                Button({ sposta = true }) { Text("Sposta in…") }
                TextButton({ sel = emptySet() }) { Text("Annulla") }
            }
        }
        GrigliaFoto(sue, sel, onLongClick = { f -> sel = if (f.id in sel) sel - f.id else sel + f.id }) { i ->
            if (sel.isNotEmpty()) { val fid = sue[i].id; sel = if (fid in sel) sel - fid else sel + fid } else apriFoto(sue, i)
        }
    }
    if (nascita) DialogoNascita(p.nascita, { nascita = false }) { Stato.impostaNascita(p.id, it) }
    if (rinomina) {
        var t by remember { mutableStateOf(p.nome ?: "") }
        val qn = Testo.normalizza(t)
        val uguali = if (qn.length < 2) emptyList() else persone.filter { it.id != id && it.nome != null && Testo.normalizza(it.nome).contains(qn) }.take(5)
        AlertDialog(
            onDismissRequest = { rinomina = false },
            title = { Text("Nome della persona") },
            text = {
                Column(Modifier.width(420.dp)) {
                    OutlinedTextField(t, { t = it }, singleLine = true, placeholder = { Text("es. Mario") })
                    if (uguali.isNotEmpty()) {
                        Text("Esiste già? Clic per unire questo gruppo:", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                        for (o in uguali) RigaPersona(o, null) { unisciIn = o; rinomina = false }
                    }
                }
            },
            confirmButton = { TextButton({ Stato.rinomina(id, t); rinomina = false }) { Text("Salva") } },
            dismissButton = { TextButton({ rinomina = false }) { Text("Annulla") } },
        )
    }
    if (unisci) DialogoScegliPersona("È la stessa persona di…", persone, id, simili, { unisci = false }) { o -> unisciIn = o; unisci = false }
    if (sposta) {
        var s2 by remember { mutableStateOf<Map<Long, Float>>(emptyMap()) }
        LaunchedEffect(sel) { s2 = withContext(Dispatchers.IO) { Stato.somiglianzeFoto(tutteSel(), id) } }
        DialogoScegliPersona("Sposta ${sel.size} foto in…", persone, id, s2, { sposta = false },
            extra = { TextButton({ sposta = false; nuova = true }) { Text("+ Nuova persona") } }) { o -> Stato.spostaFoto(tutteSel(), id, o); sel = emptySet(); sposta = false }
    }
    if (nuova) DialogoNome("Nuova persona", "Crea e sposta", { nuova = false }) { Stato.nuovaPersonaDaFoto(tutteSel(), id, it); sel = emptySet() }
    daUnire?.let { o ->
        DialogoUnioneSelettiva(foto, sorgente = o, destinazione = p, titolo = "È ${p.nome ?: "questa persona"}?",
            nota = "Gruppo senza nome, somiglianza ${((simili[o.id] ?: 0f) * 100).toInt()}%.") { daUnire = null }
    }
    unisciIn?.let { o ->
        DialogoUnioneSelettiva(foto, sorgente = p, destinazione = o, titolo = "Unisci a «${o.nome ?: "gruppo senza nome"}»") { unisciIn = null }
    }
}

/** Unione con scelta delle foto: parte tutto selezionato, clic per togliere quelle che non c'entrano */
@Composable
fun DialogoUnioneSelettiva(foto: List<FotoIdx>, sorgente: Persona, destinazione: Persona, titolo: String, nota: String? = null, chiudi: () -> Unit) {
    val sue = remember(foto, sorgente.id) { Stato.comprimiVideo(foto.filter { sorgente.id in it.persone }) }
    var scelte by remember(sorgente.id) { mutableStateOf(sue.map { it.id }.toSet()) }
    val tutte = scelte.size == sue.size
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text(titolo) },
        text = {
            Column(Modifier.width(640.dp)) {
                nota?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text("Clic sulle foto per togliere quelle che non sono ${destinazione.nome ?: "questa persona"}: resteranno nel gruppo di partenza.",
                    style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${scelte.size} di ${sue.size}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    TextButton({ scelte = sue.map { it.id }.toSet() }, enabled = !tutte) { Text("Tutte") }
                    TextButton({ scelte = emptySet() }, enabled = scelte.isNotEmpty()) { Text("Nessuna") }
                }
                Box(Modifier.height(420.dp)) {
                    GrigliaFoto(sue, scelte, lato = 120.dp, onLongClick = { f -> scelte = if (f.id in scelte) scelte - f.id else scelte + f.id }) { i ->
                        val fid = sue[i].id; scelte = if (fid in scelte) scelte - fid else scelte + fid
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                if (tutte) Stato.unisci(destinazione.id, sorgente.id) else Stato.spostaFoto(Stato.espandi(scelte, sue), sorgente.id, destinazione)
                chiudi()
            }, enabled = scelte.isNotEmpty()) { Text(if (tutte) "Unisci tutto" else "Unisci ${scelte.size} foto") }
        },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } },
    )
}

// ---------------------------------------------------------------- CARTELLE / INDICE

@Composable
fun SchermataIndice(finestra: java.awt.Window) {
    val av by Stato.avanzamento.collectAsState()
    val cartelle by Stato.cartelle.collectAsState()
    val (nFoto, nVolti, nPersone) = Stato.conteggi.collectAsState().value
    var confermaAzzera by remember { mutableStateOf(false) }
    val scorrimento = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
    androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(scorrimento), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    Column(Modifier.fillMaxSize().verticalScroll(scorrimento).padding(20.dp).widthIn(max = 900.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Cartelle e indice", style = MaterialTheme.typography.headlineSmall)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Cartelle con le foto", fontWeight = FontWeight.Bold)
                Text("Puoi aggiungere cartelle del PC, dischi esterni o chiavette. Se un'unità è scollegata, le sue foto restano cercabili.", style = MaterialTheme.typography.bodySmall)
                if (cartelle.isEmpty()) Text("Nessuna cartella: aggiungine una per iniziare (es. Immagini).", Modifier.padding(vertical = 8.dp))
                for (c in cartelle) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c + if (!File(c).isDirectory) "  (non raggiungibile)" else "", Modifier.weight(1f))
                    var port by remember(c) { mutableStateOf(Impostazioni.portatile(c)) }
                    Checkbox(port, { port = it; Impostazioni.setPortatile(c, it); if (it) Stato.scriviPortatile(c) })
                    Text("Indice sul disco", style = MaterialTheme.typography.bodySmall)
                    if (port) TextButton({ Stato.scriviPortatile(c) }, enabled = !av.attivo && File(c).isDirectory) { Text("Aggiorna ora") }
                    IconButton({ Stato.rimuoviCartella(c) }) { Icon(Icons.Default.Close, "Rimuovi") }
                }
                if (cartelle.isNotEmpty()) Text("«Indice sul disco» salva i risultati dell'analisi nella cartella nascosta .cercafoto alla radice della cartella " +
                    "(solo dati, niente foto). Se colleghi lo stesso disco al telefono, Cerca Foto per Android li usa invece di rianalizzare; vale anche al contrario.",
                    style = MaterialTheme.typography.bodySmall)
                Button({
                    val ch = JFileChooser().apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; dialogTitle = "Scegli una cartella con le foto" }
                    if (ch.showOpenDialog(finestra) == JFileChooser.APPROVE_OPTION) Stato.aggiungiCartella(ch.selectedFile)
                }) { Text("Aggiungi cartella…") }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                val nVid by Stato.nVideo.collectAsState()
                Text("Foto analizzate: $nFoto · Video: $nVid · Volti: $nVolti · Persone: $nPersone")
                // quante foto hanno già l'impronta del file (serve a riconoscerle se spostate), per cartella
                val imp by produceState(emptyMap<String, Pair<Int, Int>>(), nFoto, av.attivo, av.fase) { value = withContext(Dispatchers.IO) { runCatching { Db.impronte() }.getOrDefault(emptyMap()) } }
                if (imp.isNotEmpty()) {
                    val tot = imp.values.sumOf { it.first }; val con = imp.values.sumOf { it.second }
                    Text("Impronte dei file (per riconoscere le foto spostate): $con di $tot" + if (tot > 0) " (${con * 100L / tot}%)" else "",
                        fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                    for ((c, v) in imp.entries.sortedBy { it.key }) if (v.second < v.first)
                        Text("• $c: ${v.second} di ${v.first}" + if (!File(c).exists()) " (cartella non raggiungibile: si calcolano quando torna)" else "", style = MaterialTheme.typography.bodySmall)
                }
                when {
                    av.attivo && av.fase == "volti" -> { Text("Raggruppo i volti…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    av.attivo && av.totale > 0 -> {
                        Text(when (av.fase) { "volti_hd" -> "Rianalisi volti in alta risoluzione: "; "clip" -> "Preparo la ricerca libera e gli oggetti: "; "video" -> "Analisi video: "; "zone" -> "Calcolo i dettagli (zone) delle foto: "; "metadati" -> "Leggo i metadati (fotocamera, posizione, data di scatto): "; "attributi" -> "Ricalcolo età e abiti delle persone: "; "impronte" -> "Calcolo le impronte dei file (per riconoscere le foto spostate): "; else -> "Analisi foto: " } + "${av.fatte} di ${av.totale}" +
                            if (av.dettaglio.isNotEmpty()) " — ${av.dettaglio}" else "")
                        LinearProgressIndicator(progress = { av.fatte / av.totale.toFloat() }, modifier = Modifier.fillMaxWidth())
                    }
                    av.attivo && av.fase == "portatile" -> { Text("Salvo l'indice sul disco: ${av.dettaglio}…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    av.attivo -> { Text("Lettura delle cartelle…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    else -> Text("Indice aggiornato. All'avvio l'app controlla le foto nuove o modificate." +
                        (if (Indicizzatore.ultimoDalIndice > 0) " Nell'ultimo aggiornamento ${Indicizzatore.ultimoDalIndice} foto sono state riprese dall'indice sul disco, senza rianalizzarle." else "") +
                        (if (Indicizzatore.ultimeRitrovate > 0) " ${Indicizzatore.ultimeRitrovate} foto spostate o copiate sono state riconosciute e non rianalizzate." else ""))
                }
                // tempo che manca alla fine della fase in corso, dalla velocità degli ultimi minuti
                val resta = remember(av) { if (av.attivo) Stato.stimatore.aggiorna(av.fase, av.fatte, av.totale) else null }
                if (resta != null) Text("Manca " + Stimatore.testo(resta) + (if (av.fase == "analisi") ". Poi alcune fasi più brevi (ricerca libera, volti, metadati, video)." else ""),
                    fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                else if (av.attivo && av.totale > 0) Text("Calcolo il tempo che manca…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    if (av.attivo) OutlinedButton({ Stato.ferma() }) { Text("Ferma") } else Button({ Stato.indicizza() }) { Text("Aggiorna indice") }
                }
                var sogliaVolti by remember { mutableFloatStateOf(Impostazioni.soglia) }
                Column(Modifier.padding(top = 10.dp).widthIn(max = 520.dp)) {
                    CursoreSensibilitaVolti(sogliaVolti) { sogliaVolti = it; Impostazioni.soglia = it }
                    Text("Decide quanto devono somigliarsi due volti per finire nello stesso gruppo. Puoi sceglierla prima della prima analisi; " +
                        "dopo, per applicarla ai gruppi già fatti, usa «Sensibilità volti e riorganizza…» nella scheda Persone.",
                        style = MaterialTheme.typography.bodySmall)
                }
                var conZone by remember { mutableStateOf(Impostazioni.zone) }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Switch(conZone, { conZone = it; Impostazioni.zone = it; if (it) Stato.indicizza() else Stato.ricarica() }, enabled = Clip.disponibile)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Analisi dei dettagli")
                        Text("Calcola l'impronta di 9 zone di ogni foto: la descrizione libera e i filtri di dettaglio trovano anche oggetti piccoli. " +
                            "Richiede circa 10 volte il tempo della ricerca libera, una volta sola (si accende da sola quando selezioni una zona nel visore).",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                var conVideo by remember { mutableStateOf(Impostazioni.video) }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Switch(conVideo, { conVideo = it; Impostazioni.video = it }, enabled = Video.disponibile)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Analizza anche i video")
                        Text(if (Video.disponibile) "Estrae un fotogramma ogni pochi secondi e a ogni cambio di scena: trovi persone, oggetti e scene col minuto esatto. " +
                            "La prima volta richiede tempo se hai molti filmati." else "Componente video non trovato in questa installazione.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Scambio con Cerca Foto per Android", fontWeight = FontWeight.Bold)
                Text("Esporta un file con le persone a cui hai dato un nome e le tue correzioni (niente foto). Importandolo sul telefono, " +
                    "le stesse persone vengono riconosciute anche lì. Funziona nei due sensi.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    OutlinedButton({
                        val d = FileDialog(finestra as? Frame, "Esporta persone", FileDialog.SAVE).apply { file = "persone.cercafoto"; isVisible = true }
                        if (d.file != null) Stato.esporta(File(d.directory, d.file.let { if (it.endsWith(".cercafoto")) it else "$it.cercafoto" }))
                    }, enabled = !av.attivo) { Text("Esporta…") }
                    OutlinedButton({
                        val d = FileDialog(finestra as? Frame, "Importa persone", FileDialog.LOAD).apply { file = "*.cercafoto"; isVisible = true }
                        if (d.file != null) Stato.importa(File(d.directory, d.file))
                    }, enabled = !av.attivo) { Text("Importa…") }
                }
            }
        }
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(16.dp)) {
                Text("🔒 Privacy", fontWeight = FontWeight.Bold)
                Text("Tutta l'analisi avviene su questo PC con modelli inclusi nell'app: nessuna foto, volto o dato viene inviato in rete. " +
                    "L'indice è in ${Percorsi.base.absolutePath}.")
            }
        }
        OutlinedButton({ confermaAzzera = true }, enabled = !av.attivo) { Text("Rianalizza tutto da capo") }
        PannelloAggiornamenti()
        Text("Cerca Foto per Windows ${System.getProperty("jpackage.app-version") ?: ""} · Pony10 · Modelli: FaceNet (Apache 2.0), UltraFace (MIT), età/sesso (MIT), CLIP multilingue (Apache 2.0 / MIT) · Video: FFmpeg (LGPL 2.1, ffmpeg.org) · Luoghi: GeoNames (CC BY 4.0, geonames.org)", style = MaterialTheme.typography.bodySmall)
    }
    }
    if (confermaAzzera) AlertDialog(
        onDismissRequest = { confermaAzzera = false },
        title = { Text("Rianalizzare tutto?") },
        text = { Text("Cancello l'indice e rianalizzo tutte le foto. I nomi delle persone e le etichette andranno persi (esportali prima, se vuoi).") },
        confirmButton = { TextButton({ Stato.azzera(); confermaAzzera = false }) { Text("Rianalizza") } },
        dismissButton = { TextButton({ confermaAzzera = false }) { Text("Annulla") } },
    )
}
