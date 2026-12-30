package eu.iz2oii.cercafoto

import androidx.compose.foundation.horizontalScroll

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.filled.Delete
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

private val SUGGERIMENTI = listOf(
    "Persone", "Gruppi", "Selfie", "Sorrisi", "Animali", "Cani", "Gatti", "Cibo", "Mare", "Montagna",
    "Natura", "Neve", "Città", "Auto", "Feste", "Bambini", "Donne", "Uomini", "Anziani", "Giovani",
    "Capelli biondi", "Rosso", "Blu", "Verde", "Colorate", "Documenti", "Scontrini", "Screenshot", "Chiavetta",
)

// ---------------------------------------------------------------- CERCA

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchermataCerca(vm: AppVM, apri: (List<FotoIdx>, Int) -> Unit, vaiIndice: () -> Unit) {
    val ctx = LocalContext.current
    val q by vm.query.collectAsStateWithLifecycle()
    val ris by vm.risultati.collectAsStateWithLifecycle()
    val foto by vm.foto.collectAsStateWithLifecycle()
    val persone by vm.persone.collectAsStateWithLifecycle()
    val av by vm.avanzamento.collectAsStateWithLifecycle()
    val caricato by vm.caricato.collectAsStateWithLifecycle()
    val filtri by vm.filtri.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    var selezione by remember { mutableStateOf(setOf<Long>()) }
    var pannelloFiltri by remember { mutableStateOf(false) }
    var azione by remember { mutableStateOf<TipoOp?>(null) }
    var aggiungiPersona by remember { mutableStateOf(false) }
    val selezionate = remember(selezione, ris) { ris.filter { it.id in selezione } }
    if (selezione.isNotEmpty()) androidx.activity.compose.BackHandler { selezione = emptySet() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        if (selezione.isNotEmpty()) {
            // Barra della selezione multipla
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton({ selezione = emptySet() }) { Icon(Icons.Default.Close, "Annulla selezione") }
                Text("${selezione.size} selezionate", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                TextButton({ selezione = ris.map { it.id }.toSet() }) { Text("Tutte") }
                IconButton({ condividi(ctx, selezionate) }) { Icon(Icons.Default.Share, "Condividi") }
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Altro") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Copia in…") }, { menu = false; azione = TipoOp.COPIA })
                        DropdownMenuItem({ Text("Sposta in…") }, { menu = false; azione = TipoOp.SPOSTA })
                        DropdownMenuItem({ Text("Elimina…") }, { menu = false; azione = TipoOp.ELIMINA })
                        DropdownMenuItem({ Text("Aggiungi a una persona…") }, { menu = false; aggiungiPersona = true })
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = q, onValueChange = { vm.query.value = it },
                    modifier = Modifier.weight(1f).padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                    placeholder = { Text(if (vm.perFile.collectAsStateWithLifecycle().value) "IMG_2023, Vacanze, DSC_00??…" else "cane al mare, Mario, 2024…") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (q.isNotEmpty()) IconButton({ vm.query.value = "" }) { Icon(Icons.Default.Close, "Cancella") } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                )
                BadgedBox(badge = { if (filtri.attivi > 0) Badge { Text("${filtri.attivi}") } }, Modifier.padding(horizontal = 8.dp)) {
                    IconButton({ pannelloFiltri = true }) { Icon(Icons.AutoMirrored.Filled.List, "Filtri") }
                }
            }
        }
        if (filtri.attivi > 0) {
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(descriviFiltri(filtri)) { (testo, togli) ->
                    InputChip(true, { vm.filtri.value = togli(vm.filtri.value) }, label = { Text(testo) },
                        trailingIcon = { Icon(Icons.Default.Close, "Togli", Modifier.size(16.dp)) })
                }
            }
        } else {
            val nomi = persone.filter { it.nome != null && !it.nascosta }.map { it.nome!! }
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(nomi + SUGGERIMENTI) { s ->
                    SuggestionChip(onClick = { vm.query.value = s; focus.clearFocus() }, label = { Text(s) })
                }
            }
        }
        BannerUnita(vm)
        val nVideo by vm.nVideo.collectAsStateWithLifecycle()
        val tipo by vm.tipo.collectAsStateWithLifecycle()
        val perFile by vm.perFile.collectAsStateWithLifecycle()
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(!perFile, { vm.perFile.value = false }, label = { Text("Contenuto") })
            FilterChip(perFile, { vm.perFile.value = true }, label = { Text("Nome file e cartella") })
            if (nVideo > 0) {
                Spacer(Modifier.width(6.dp))
                FilterChip(tipo == null, { vm.tipo.value = null }, label = { Text("Tutto") })
                FilterChip(tipo == "foto", { vm.tipo.value = "foto" }, label = { Text("Foto") })
                FilterChip(tipo == "video", { vm.tipo.value = "video" }, label = { Text("Video ($nVideo)") })
            }
        }
        if (av.attivo && av.totale > 0) {
            LinearProgressIndicator(
                progress = { av.fatte / av.totale.toFloat() },
                modifier = Modifier.fillMaxWidth().padding(12.dp, 4.dp)
            )
            Text("Indicizzazione: ${av.fatte} di ${av.totale} — i risultati crescono man mano",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
        }
        if (caricato && foto.isEmpty() && !av.attivo) {
            Card(Modifier.fillMaxWidth().padding(12.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Indice vuoto", fontWeight = FontWeight.Bold)
                    Text("Avvia l'analisi delle foto dalla scheda Indice.")
                    TextButton(onClick = vaiIndice) { Text("Vai a Indice") }
                }
            }
        } else {
            Text(
                (if (q.isBlank() && filtri.attivi == 0) "${ris.size} elementi indicizzati" else "${ris.size} trovati") +
                    if (selezione.isEmpty() && ris.isNotEmpty()) " · tieni premuto per selezionare" else "",
                style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(12.dp, 6.dp)
            )
        }
        GrigliaFoto(
            ris, selezionate = selezione,
            onLongClick = { f -> focus.clearFocus(); selezione = if (f.id in selezione) selezione - f.id else selezione + f.id },
        ) { i ->
            focus.clearFocus()
            if (selezione.isNotEmpty()) { val id = ris[i].id; selezione = if (id in selezione) selezione - id else selezione + id }
            else apri(ris, i)
        }
    }

    if (pannelloFiltri) PannelloFiltri(vm, filtri, { vm.filtri.value = it }) { pannelloFiltri = false }
    if (aggiungiPersona) DialogoAggiungiPersona(vm, selezionate, { aggiungiPersona = false }) { selezione = emptySet() }
    azione?.let { t ->
        DialogoAzione(vm, t, selezionate, chiudi = { azione = null }) { selezione = emptySet() }
    }
}

/** Proposta di aggiungere un'unità USB appena collegata */
@Composable
fun BannerUnita(vm: AppVM, inIndice: Boolean = false) {
    val nuove by vm.unitaNuove.collectAsStateWithLifecycle()
    val apri = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.data?.let { vm.aggiungiCartella(it) }
    }
    for (u in nuove) Card(Modifier.fillMaxWidth().padding(12.dp, 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(14.dp)) {
            Text("Unità collegata: ${u.nome}", fontWeight = FontWeight.Bold)
            Text("Vuoi cercare le foto anche qui? Nel selettore conferma la cartella principale dell'unità (o una sua cartella) e tocca «Usa questa cartella».",
                style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ runCatching { apri.launch(u.intent) } }) { Text("Aggiungi") }
                if (!inIndice) TextButton({ vm.rifiutaUnita(u.uuid) }) { Text("Non ora") }
            }
        }
    }
}

fun condividi(ctx: Context, lista0: List<FotoIdx>) {
    if (lista0.isEmpty()) return
    // per i video si condivide il filmato, non il fotogramma
    val uri = lista0.map { it.video ?: it.uri }.distinct()
    val tipo = if (lista0.any { it.isVideo }) (if (lista0.all { it.isVideo }) "video/*" else "*/*") else "image/*"
    val i = if (uri.size == 1) Intent(Intent.ACTION_SEND).setType(tipo).putExtra(Intent.EXTRA_STREAM, uri[0])
    else Intent(Intent.ACTION_SEND_MULTIPLE).setType(tipo)
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uri))
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(i, "Condividi"))
}

val NOMI_ETA = mapOf("bambini" to "Bambini (0-12)", "ragazzi" to "Ragazzi (13-29)", "adulti" to "Adulti (30-59)", "anziani" to "Anziani (60+)")
val NOMI_CAPELLI = mapOf("nero" to "Neri", "castano" to "Castani", "biondo" to "Biondi", "rosso" to "Rossi", "grigio" to "Grigi/bianchi")
private val NOMI_PERSONE = mapOf(0 to "Nessuna persona", 1 to "Una persona", 2 to "Due persone", 3 to "Gruppo (3+)")

fun descriviFiltri(f: Filtri): List<Pair<String, (Filtri) -> Filtri>> = buildList {
    f.sesso?.let { add((if (it == "donna") "Donna" else "Uomo") to { x: Filtri -> x.copy(sesso = null) }) }
    f.eta?.let { add((NOMI_ETA[it] ?: it) to { x: Filtri -> x.copy(eta = null) }) }
    f.capelli?.let { add("Capelli ${NOMI_CAPELLI[it]?.lowercase()}" to { x: Filtri -> x.copy(capelli = null) }) }
    f.abiti?.let { add("Abiti $it" to { x: Filtri -> x.copy(abiti = null) }) }
    f.persone?.let { add((NOMI_PERSONE[it] ?: "") to { x: Filtri -> x.copy(persone = null) }) }
    f.album?.let { add("Cartella: $it" to { x: Filtri -> x.copy(album = null) }) }
    f.fotocamera?.let { add("Fotocamera: $it" to { x: Filtri -> x.copy(fotocamera = null) }) }
    f.gps?.let { add((if (it) "Con posizione" else "Senza posizione") to { x: Filtri -> x.copy(gps = null) }) }
    f.luogo?.let { add("Luogo: ${Luoghi.descrizione(it)?.substringBefore(" (") ?: it}" to { x: Filtri -> x.copy(luogo = null) }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Scelte(titolo: String, opzioni: List<Pair<T, String>>, valore: T?, scegli: (T?) -> Unit) {
    Text(titolo, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((v, nome) in opzioni) FilterChip(valore == v, { scegli(if (valore == v) null else v) }, label = { Text(nome) })
    }
}

@Composable
fun PannelloFiltri(vm: AppVM, iniziali: Filtri, applica: (Filtri) -> Unit, chiudi: () -> Unit) {
    var f by remember { mutableStateOf(iniziali) }
    val foto by vm.foto.collectAsStateWithLifecycle()
    val album = remember(foto) { foto.groupingBy { it.album }.eachCount().entries.filter { it.key.isNotBlank() }.sortedByDescending { it.value } }
    var tutteCartelle by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Filtri") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Età, sesso e capelli sono stime: valgono sulla stessa persona e solo per volti abbastanza grandi.",
                    style = MaterialTheme.typography.bodySmall)
                Scelte("Persone nella foto", NOMI_PERSONE.toList(), f.persone) { f = f.copy(persone = it) }
                Scelte("Sesso", listOf("donna" to "Donna", "uomo" to "Uomo"), f.sesso) { f = f.copy(sesso = it) }
                Scelte("Età", NOMI_ETA.toList(), f.eta) { f = f.copy(eta = it) }
                Scelte("Capelli", NOMI_CAPELLI.toList(), f.capelli) { f = f.copy(capelli = it) }
                Scelte("Colore abiti", Colori.NOMI.map { it to it }, f.abiti) { f = f.copy(abiti = it) }
                val elenco = if (tutteCartelle) album else album.take(8)
                Scelte("Cartella", elenco.map { it.key to "${it.key} (${it.value})" }, f.album) { f = f.copy(album = it) }
                if (album.size > 8) TextButton({ tutteCartelle = !tutteCartelle }) { Text(if (tutteCartelle) "Meno cartelle" else "Tutte le cartelle (${album.size})") }
                val camere = remember(foto) { foto.filter { it.fotocamera.isNotBlank() }.groupingBy { it.fotocamera }.eachCount().entries.sortedByDescending { it.value } }
                if (camere.isNotEmpty()) Scelte("Fotocamera", camere.take(12).map { it.key to "${it.key} (${it.value})" }, f.fotocamera) { f = f.copy(fotocamera = it) }
                Scelte("Posizione GPS", listOf(true to "Con posizione", false to "Senza posizione"), f.gps) { f = f.copy(gps = it) }
                val luoghi = remember(foto) { foto.filter { it.luogo != 0 }.groupingBy { it.luogo }.eachCount().entries.sortedByDescending { it.value }.take(20) }
                if (luoghi.isNotEmpty()) Scelte("Luogo (i più frequenti)", luoghi.map { it.key to "${Luoghi.descrizione(it.key)?.substringBefore(" (")?.substringBefore(",") ?: it.key} (${it.value})" }, f.luogo) { f = f.copy(luogo = it) }
            }
        },
        confirmButton = { TextButton({ applica(f); chiudi() }) { Text("Applica") } },
        dismissButton = { TextButton({ applica(Filtri()); chiudi() }) { Text("Azzera") } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GrigliaFoto(
    lista: List<FotoIdx>, modifier: Modifier = Modifier, selezionate: Set<Long> = emptySet(),
    onLongClick: ((FotoIdx) -> Unit)? = null,
    /** per foto: quanti file identici in più esistono (mostrato come «×N» sull'anteprima) */
    copie: Map<Long, Int> = emptyMap(),
    onClick: (Int) -> Unit,
) {
    val ctx = LocalContext.current
    // se per qualche motivo la stessa foto compare due volte, chiavi diverse invece di far chiudere l'app
    val unici = remember(lista) { lista.mapTo(HashSet(lista.size)) { it.id }.size == lista.size }
    LazyVerticalGrid(GridCells.Adaptive(100.dp), modifier.fillMaxSize(), contentPadding = PaddingValues(2.dp)) {
        items(lista.size, key = { if (unici) lista[it].id else "${lista[it].id}#$it" }) { i ->
            val f = lista[i]
            val sel = f.id in selezionate
            Box(Modifier.aspectRatio(1f).padding(1.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .combinedClickable(onClick = { onClick(i) }, onLongClick = onLongClick?.let { cb -> { cb(f) } })) {
                AsyncImage(
                    model = ImageRequest.Builder(ctx).data(f.uri).size(300).build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().padding(if (sel) 10.dp else 0.dp)
                )
                if (sel) Icon(Icons.Default.CheckCircle, "Selezionata", Modifier.align(Alignment.TopStart).padding(4.dp),
                    tint = MaterialTheme.colorScheme.primary)
                (copie[f.id] ?: 0).takeIf { it > 0 }?.let { n ->
                    Text("×${n + 1}", color = Color.White, style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).background(Color(0xC0B00020), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
                }
                if (f.isVideo) Text(
                    "▶ " + tempoVideo(f.tempo) + if (f.momenti.size > 1) " ·${f.momenti.size}" else "",
                    color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomStart).padding(3.dp)
                        .background(Color(0xB0000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
    }
}

// ---------------------------------------------------------------- COPIA / SPOSTA / ELIMINA

@Composable
fun DialogoAzione(vm: AppVM, tipo: TipoOp, tutte: List<FotoIdx>, chiudi: () -> Unit, fatto: () -> Unit) {
    // copia, sposta ed elimina valgono per le foto; i video si gestiscono dalla Galleria
    val lista = tutte.filter { !it.isVideo }
    if (lista.isEmpty()) {
        AlertDialog(onDismissRequest = chiudi, title = { Text("Video") },
            text = { Text("Copia, sposta ed elimina funzionano sulle foto. Per i video usa la Galleria o l'app File.") },
            confirmButton = { TextButton(chiudi) { Text("OK") } })
        return
    }
    val n = (if (lista.size == 1) "questa foto" else "${lista.size} foto") + if (lista.size < tutte.size) " (i video selezionati restano dove sono)" else ""
    if (tipo == TipoOp.ELIMINA || tipo == TipoOp.CESTINO) {
        val esterne = lista.count { it.cartella != null }
        AlertDialog(
            onDismissRequest = chiudi,
            title = { Text("Eliminare $n?") },
            text = {
                val nota = if (esterne > 0) "\n\n$esterne foto sono su unità esterne: vengono eliminate subito (lì non c'è cestino)." else ""
                Text("Il cestino tiene le foto per 30 giorni e si possono recuperare.$nota\n\nAndroid ti chiederà una conferma.")
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton({ vm.esegui(TipoOp.CESTINO, lista); chiudi(); fatto() }) { Text("Sposta nel cestino") }
                    TextButton({ vm.esegui(TipoOp.ELIMINA, lista); chiudi(); fatto() }) {
                        Text("Elimina definitivamente", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            dismissButton = { TextButton(chiudi) { Text("Annulla") } },
        )
    } else {
        DialogoDestinazione(vm, if (tipo == TipoOp.COPIA) "Copia $n in…" else "Sposta $n in…", chiudi) { d ->
            vm.esegui(tipo, lista, d); chiudi(); fatto()
        }
    }
}

@Composable
fun DialogoDestinazione(vm: AppVM, titolo: String, chiudi: () -> Unit, scegli: (Destinazione) -> Unit) {
    val cartelle by vm.cartelleGalleria.collectAsStateWithLifecycle()
    val esterne by vm.cartelle.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.caricaCartelleGalleria() }
    var nuova by remember { mutableStateOf(false) }
    var nomeNuova by remember { mutableStateOf("") }
    val selettore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u ->
        if (u != null) {
            val ctx = vm.getApplication<android.app.Application>()
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            scegli(Destinazione.Albero(u.toString()))
        }
    }
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text(titolo) },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                item {
                    if (nuova) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(nomeNuova, { nomeNuova = it.replace("/", "") }, Modifier.weight(1f), singleLine = true,
                                label = { Text("Nuova cartella in Pictures") })
                            TextButton({
                                if (nomeNuova.isNotBlank()) scegli(Destinazione.Galleria("Pictures/${nomeNuova.trim()}/"))
                            }) { Text("OK") }
                        }
                    } else TextButton({ nuova = true }) { Text("+ Nuova cartella") }
                    TextButton({ selettore.launch(null) }) { Text("Altra posizione / chiavetta USB…") }
                    HorizontalDivider()
                }
                items(esterne.toList()) { t ->
                    Text(nomeCartella(t), Modifier.fillMaxWidth().clickable { scegli(Destinazione.Albero(t)) }.padding(10.dp))
                }
                items(cartelle, key = { it.volume + it.percorso }) { c ->
                    Column(Modifier.fillMaxWidth().clickable { scegli(Destinazione.Galleria(c.percorso)) }.padding(10.dp)) {
                        Text(c.percorso.trimEnd('/').substringAfterLast('/'), fontWeight = FontWeight.Bold)
                        Text(
                            (if (c.volume == "external_primary") "" else "Scheda SD · ") + c.percorso.trimEnd('/') + " · ${c.n} foto",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(chiudi) { Text("Annulla") } },
    )
}

// ---------------------------------------------------------------- VISORE

private val formatoData = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.ITALIAN)

@Composable
fun Visore(vm: AppVM, lista: List<FotoIdx>, iniziale: Int, apriPersona: (Long) -> Unit = {}, chiudi: () -> Unit) {
    val ctx = LocalContext.current
    val persone by vm.persone.collectAsStateWithLifecycle()
    val stato = rememberPagerState(initialPage = iniziale.coerceIn(0, max(0, lista.size - 1))) { lista.size }
    val tutte by vm.foto.collectAsStateWithLifecycle()
    var info by remember { mutableStateOf(false) }
    var modifica by remember { mutableStateOf(false) }
    var azione by remember { mutableStateOf<TipoOp?>(null) }
    var dettagli by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var volti by remember { mutableStateOf<List<VoltoInfo>>(emptyList()) }
    var voltoScelto by remember { mutableStateOf<VoltoInfo?>(null) }
    var aggiungiPersona by remember { mutableStateOf(false) }
    val zoom = remember { HashMap<Long, ZoomStato>() }
    var lente by remember { mutableStateOf(false) }
    var regola by remember { mutableStateOf(false) }
    var reg by remember { mutableStateOf(Regolazioni()) }
    val basi = remember { HashMap<Long, ImageBitmap>() }
    var messaggio by remember { mutableStateOf<String?>(null) }
    var lettore by remember { mutableStateOf<Long?>(null) }
    var metadati by remember { mutableStateOf(false) }
    var copie by remember { mutableStateOf(false) }
    var dove by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(stato.settledPage) {
        val id = lista.getOrNull(stato.settledPage)?.id
        zoom.forEach { (k, z) -> if (k != id) z.azzera() }
        reg = Regolazioni()
    }
    val idCorrente = lista.getOrNull(stato.currentPage)?.id
    val zCorrente = idCorrente?.let { zoom.getOrPut(it) { ZoomStato() } }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            stato, Modifier.fillMaxSize(), key = { lista[it].id },
            userScrollEnabled = zCorrente?.ingrandita != true && !lente,
        ) { p ->
            val fp = lista[p]
            FotoZoom(
                fp.uri, zoom.getOrPut(fp.id) { ZoomStato() },
                filtro = if (fp.id == idCorrente) reg.filtro() else null,
                lente = lente && fp.id == idCorrente,
                caricata = { basi[fp.id] = it.base; if (basi.size > 6) basi.keys.filter { k -> k != fp.id }.take(basi.size - 6).forEach(basi::remove) },
            ) { if (!regola) info = !info else regola = false }
        }
        val f0 = lista.getOrNull(stato.currentPage) ?: return@Box
        val f = tutte.firstOrNull { it.id == f0.id } ?: f0
        LaunchedEffect(f.id, f.album, info) {
            if (info) dettagli = withContext(Dispatchers.IO) { runCatching { Operazioni.dettagli(ctx, f) }.getOrDefault(emptyList()) }
        }
        LaunchedEffect(f.id, f.persone, info) { volti = if (info) vm.voltiFoto(f.id) else emptyList() }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(chiudi) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro", tint = Color.White) }
            Text("${stato.currentPage + 1} / ${lista.size}", color = Color.White, modifier = Modifier.weight(1f))
            if (zCorrente?.ingrandita == true) TextButton({ zCorrente.azzera() }) { Text("Adatta", color = Color.White) }
            IconButton({ lente = !lente }) {
                Icon(Icons.Default.Search, "Lente", tint = if (lente) Color(0xFFFFD54F) else Color.White)
            }
            IconButton({ regola = !regola; if (regola) info = false }) {
                Icon(Icons.Default.Edit, "Luce e colore", tint = if (regola || !reg.neutra) Color(0xFFFFD54F) else Color.White)
            }
            IconButton({ info = !info; if (info) regola = false }) { Icon(Icons.Default.Info, "Dettagli", tint = Color.White) }
            if (f.isVideo) IconButton({ lettore = f.tempo }) { Icon(Icons.Default.PlayArrow, "Riproduci da qui", tint = Color.White) }
            IconButton({ condividi(ctx, listOf(f)) }) { Icon(Icons.Default.Share, "Condividi", tint = Color.White) }
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Altro", tint = Color.White) }
                DropdownMenu(menu, { menu = false }) {
                    if (f.isVideo) DropdownMenuItem({ Text("Apri il video in un'altra app") }, {
                        menu = false
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(f.video, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                    }) else {
                        DropdownMenuItem({ Text("Copia in…") }, { menu = false; azione = TipoOp.COPIA })
                        DropdownMenuItem({ Text("Sposta in…") }, { menu = false; azione = TipoOp.SPOSTA })
                        DropdownMenuItem({ Text("Elimina…") }, { menu = false; azione = TipoOp.ELIMINA })
                    }
                    DropdownMenuItem({ Text("Modifica etichette") }, { menu = false; modifica = true })
                    DropdownMenuItem({ Text("Aggiungi a una persona…") }, { menu = false; aggiungiPersona = true })
                    DropdownMenuItem({ Text("Altre foto di questa cartella") }, {
                        menu = false; vm.query.value = ""; vm.filtri.value = Filtri(album = f.album); chiudi()
                    })
                }
            }
        }
        if (lente) Text(
            "Lente attiva: trascina il dito sulla foto. Pizzica per ingrandire, tocca 🔍 per spegnerla.",
            color = Color.White, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)
                .background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(8.dp)
        )
        if (regola) Surface(
            color = Color(0xE6000000), contentColor = Color.White,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
        ) {
            PannelloRegolazioni(
                reg, { reg = it },
                auto = { reg = if (reg.auto != null) reg.copy(auto = null) else reg.copy(auto = basi[f.id]?.let { Regolazioni.livelliAuto(it) }) },
                salva = {
                    val r0 = reg
                    scope.launch {
                        messaggio = "Salvataggio in corso…"
                        messaggio = runCatching { "Copia salvata in " + salvaCopiaModificata(ctx, f, r0) + " (sarà indicizzata al prossimo aggiornamento)" }
                            .getOrElse { "Errore: ${it.message}" }
                    }
                },
                modifier = Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)
                    .heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            )
        }
        messaggio?.let { m ->
            LaunchedEffect(m) { if (!m.endsWith("…")) { kotlinx.coroutines.delay(4000); messaggio = null } }
            Text(m, color = Color.White, modifier = Modifier.align(Alignment.Center).padding(24.dp)
                .background(Color(0xCC000000), RoundedCornerShape(8.dp)).padding(12.dp))
        }
        if (info) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC000000))
                    .navigationBarsPadding().padding(16.dp).heightIn(max = 380.dp).verticalScroll(rememberScrollState())
            ) {
                Text(formatoData.format(Date(f.data)), color = Color.White, fontWeight = FontWeight.Bold)
                if (f.isVideo) {
                    Text("Video «${f.nome}» · momento ${tempoVideo(f.tempo)} di ${tempoVideo(f.durata)}", color = Color.White)
                    Button({ lettore = f.tempo }, Modifier.padding(vertical = 4.dp)) { Text("▶ Riproduci da ${tempoVideo(f.tempo)}") }
                    val trovati = f0.momenti.toSet()
                    val momenti = remember(tutte, f.video) { tutte.filter { it.video == f.video }.sortedBy { it.tempo } }
                    Text("Momenti del video (tocca per riprodurre da lì" + (if (trovati.size > 1) "; in giallo quelli trovati" else "") + "):",
                        color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                        items(momenti, key = { it.id }) { m ->
                            val evid = m.id in trovati || m.id == f.id
                            Column(Modifier.width(76.dp).clickable { lettore = m.tempo }, horizontalAlignment = Alignment.CenterHorizontally) {
                                AsyncImage(ImageRequest.Builder(ctx).data(m.uri).size(200).build(), null, contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(72.dp, 54.dp).clip(RoundedCornerShape(4.dp))
                                        .then(if (evid) Modifier.background(Color(0xFFFFB300)).padding(2.dp) else Modifier))
                                Text(tempoVideo(m.tempo), color = if (evid) Color(0xFFFFD54F) else Color.LightGray, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                if (dettagli.isEmpty()) Text("${f.album} · ${f.nome}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                for ((k, v) in dettagli) Text("$k: $v", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                if (f.luogo != 0) Luoghi.descrizione(f.luogo)?.let { Text("Luogo: $it", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold) }
                Row {
                    if (f.lat != null && f.lon != null) TextButton({
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${f.lat},${f.lon}?q=${f.lat},${f.lon}"))) }
                    }) { Text("Apri sulla mappa") }
                    TextButton({ metadati = true }) { Text("Metadati") }
                    if (!f.isVideo) TextButton({ dove = true }) { Text("Dove si trova") }
                    if (f.copie > 0) TextButton({ copie = true }) { Text("Copie unite (${f.copie})") }
                }
                val nomi = persone.filter { it.id in f.persone }.map { it.nome ?: "persona senza nome" }
                if (f.volti > 0) Text("Volti: ${f.volti}" + if (nomi.isNotEmpty()) " — ${nomi.joinToString(", ")}" else "", color = Color.White)
                for (a in f.attr) Text("• " + descriviVolto(a, persone), color = Color.White, style = MaterialTheme.typography.bodySmall)
                if (volti.isNotEmpty()) {
                    Text("Tocca un volto per vedere o cambiare il gruppo (✋ = aggiunta a mano):", color = Color.LightGray, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                        items(volti, key = { it.id }) { v ->
                            val pers = persone.firstOrNull { it.id == v.persona }
                            Column(Modifier.width(72.dp).clickable { voltoScelto = v }, horizontalAlignment = Alignment.CenterHorizontally) {
                                VoltoMini(v.id, f.uri, v.l, v.t, v.r, v.b, 56.dp)
                                Text(
                                    (if (v.manuale) "✋ " else "") + (pers?.nome ?: if (pers != null) "senza nome" else "nessun gruppo"),
                                    color = if (pers?.nome != null) Color.White else Color.LightGray, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
                if (f.etichette.isNotEmpty())
                    Text("Contiene: " + f.etichette.entries.sortedByDescending { it.value }.joinToString(", ") { Dizionario.italiano(it.key) },
                        color = Color.White)
                if (f.manuali.isNotEmpty()) Text("Tue etichette: " + f.manuali.joinToString(", "), color = Color(0xFFFFD54F))
                if (f.colori.isNotEmpty())
                    Text("Colori: " + f.colori.entries.sortedByDescending { it.value }.take(4).joinToString(", ") { "${it.key} ${it.value}%" },
                        color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                val testoLetto by produceState("", f.id, f.testo.isNotEmpty()) { value = if (f.testo.isNotEmpty()) vm.testoFoto(f.id) else "" }
                if (testoLetto.isNotBlank())
                    Text("Testo letto: " + testoLetto.take(400).replace('\n', ' '), color = Color.LightGray,
                        style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton({
                        val i = if (f.isVideo) Intent(Intent.ACTION_VIEW).setDataAndType(f.video, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        else Intent(Intent.ACTION_VIEW).setDataAndType(f.uri, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        runCatching { ctx.startActivity(i) }
                    }) { Text(if (f.isVideo) "Apri video" else if (f.cartella != null) "Apri con…" else "Apri in Galleria") }
                    TextButton({ modifica = true }) { Text("Etichette") }
                    dettagli.firstOrNull { it.first == "Posizione" }?.let { (_, pos) ->
                        TextButton({
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + pos.replace(" ", "")))) }
                        }) { Text("Mappa") }
                    }
                }
            }
        }
    }
    if (metadati) lista.getOrNull(stato.currentPage)?.let { x -> DialogoMetadati(vm, tutte.firstOrNull { it.id == x.id } ?: x) { metadati = false } }
    if (copie) lista.getOrNull(stato.currentPage)?.let { x -> DialogoCopie(vm, x) { copie = false } }
    if (dove) lista.getOrNull(stato.currentPage)?.let { x -> DialogoDove(vm, x) { dove = false } }
    lettore?.let { ms ->
        lista.getOrNull(stato.currentPage)?.video?.let { v -> LettoreVideo(v, ms) { lettore = null } }
    }
    if (aggiungiPersona) lista.getOrNull(stato.currentPage)?.let { x ->
        DialogoAggiungiPersona(vm, listOf(x), { aggiungiPersona = false }) {}
    }
    voltoScelto?.let { v ->
        val f = lista.getOrNull(stato.currentPage)
        if (f != null) DialogoVolto(vm, v, f.uri, persone, { voltoScelto = null }) { id -> voltoScelto = null; apriPersona(id) }
    }
    azione?.let { t ->
        val f = lista.getOrNull(stato.currentPage)?.let { x -> tutte.firstOrNull { it.id == x.id } ?: x }
        if (f != null) DialogoAzione(vm, t, listOf(f), chiudi = { azione = null }) { if (t != TipoOp.COPIA) chiudi() }
    }
    if (modifica) {
        val f = lista.getOrNull(stato.currentPage)?.let { x -> tutte.firstOrNull { it.id == x.id } ?: x }
        if (f != null) DialogoEtichette(f, { modifica = false }) { man, rim -> vm.salvaEtichette(f.id, man, rim) }
    }
}

/** Lettore video interno: parte dal punto indicato */
@Composable
fun LettoreVideo(uri: Uri, ms: Long, chiudi: () -> Unit) {
    androidx.compose.ui.window.Dialog(chiudi, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { c ->
                    android.widget.VideoView(c).apply {
                        val mc = android.widget.MediaController(c)
                        mc.setAnchorView(this); setMediaController(mc)
                        setOnPreparedListener { mp -> mp.seekTo(ms, android.media.MediaPlayer.SEEK_CLOSEST); mp.start(); mc.show(3000) }
                        setOnErrorListener { _, _, _ -> android.widget.Toast.makeText(c, "Impossibile riprodurre questo video qui: usa «Apri video»", android.widget.Toast.LENGTH_LONG).show(); true }
                        setVideoURI(uri)
                    }
                },
                onRelease = { it.stopPlayback() },
                modifier = Modifier.align(Alignment.Center).fillMaxWidth(),
            )
            IconButton(chiudi, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(4.dp)) {
                Icon(Icons.Default.Close, "Chiudi", tint = Color.White)
            }
        }
    }
}

@Composable
fun DialogoVolto(vm: AppVM, v: VoltoInfo, uri: Uri, persone: List<Persona>, chiudi: () -> Unit, apriPersona: (Long) -> Unit) {
    val attuale = persone.firstOrNull { it.id == v.persona }
    var scegli by remember { mutableStateOf(false) }
    var nuovoNome by remember { mutableStateOf<String?>(null) }
    var simili by remember { mutableStateOf<Map<Long, Float>>(emptyMap()) }
    var nonVolto by remember { mutableStateOf(false) }
    LaunchedEffect(v.id) { simili = vm.somiglianzeVolto(v.id) }
    when {
        nonVolto -> DialogoNonVolto(vm, 1, chiudi) { vm.nonVolti(listOf(v.id), it); chiudi() }
        nuovoNome != null -> AlertDialog(
            onDismissRequest = chiudi,
            title = { Text("Nuova persona") },
            text = { OutlinedTextField(nuovoNome!!, { nuovoNome = it }, singleLine = true, placeholder = { Text("Nome") }) },
            confirmButton = {
                TextButton({ if (nuovoNome!!.isNotBlank()) { vm.nuovaPersonaDaVolto(v.id, nuovoNome!!); chiudi() } }) { Text("Crea") }
            },
            dismissButton = { TextButton(chiudi) { Text("Annulla") } },
        )
        scegli -> DialogoScegliPersona("Sposta questo volto in…", persone, v.persona, simili, chiudi,
            extra = { TextButton({ scegli = false; nuovoNome = "" }) { Text("+ Nuova persona") } }) { o ->
            vm.assegnaVolto(v.id, o.id, o.nome); chiudi()
        }
        else -> AlertDialog(
            onDismissRequest = chiudi,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    VoltoMini(v.id, uri, v.l, v.t, v.r, v.b, 56.dp)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(attuale?.nome ?: if (attuale != null) "Gruppo senza nome" else "Nessun gruppo")
                        attuale?.let { Text("${it.foto} foto nel gruppo", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            },
            text = {
                if (v.manuale) Column(Modifier.verticalScroll(rememberScrollState())) {
                    SezioneEtaVolto(vm, v.id)
                    Text("Foto collegata a mano a questa persona.", style = MaterialTheme.typography.bodySmall)
                    if (attuale != null) TextButton({ apriPersona(attuale.id) }) { Text("Apri il gruppo") }
                    TextButton({ vm.rimuoviAssociazione(v.id); chiudi() }) { Text("Togli da questa persona", color = MaterialTheme.colorScheme.error) }
                } else Column(Modifier.verticalScroll(rememberScrollState())) {
                    SezioneEtaVolto(vm, v.id)
                    if (!v.conVettore) Text("Volto troppo piccolo per il riconoscimento automatico, ma puoi assegnarlo a mano.",
                        style = MaterialTheme.typography.bodySmall)
                    if (attuale != null) TextButton({ apriPersona(attuale.id) }) { Text("Apri il gruppo") }
                    if (attuale != null && attuale.coverVolto != v.id) TextButton({ vm.impostaCopertina(attuale.id, v.id); chiudi() }) { Text("Usa come foto della persona") }
                    TextButton({ scegli = true }) { Text(if (attuale != null) "Sposta in un'altra persona…" else "Assegna a una persona…") }
                    TextButton({ nuovoNome = "" }) { Text("Crea una nuova persona") }
                    if (attuale != null) TextButton({ vm.assegnaVolto(v.id, Db.ESCLUSO, null); chiudi() }) {
                        Text("Togli dal gruppo", color = MaterialTheme.colorScheme.error)
                    }
                    TextButton({ nonVolto = true }) { Text("Non è un volto… (animale, oggetto)", color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(chiudi) { Text("Chiudi") } },
        )
    }
}

/** Collega a mano una o più foto a una persona con nome, anche se il volto non si vede */
@Composable
fun DialogoAggiungiPersona(vm: AppVM, lista: List<FotoIdx>, chiudi: () -> Unit, fatto: () -> Unit) {
    val persone by vm.persone.collectAsStateWithLifecycle()
    var nuovoNome by remember { mutableStateOf<String?>(null) }
    val n = if (lista.size == 1) "questa foto" else "${lista.size} foto"
    if (nuovoNome != null) {
        AlertDialog(
            onDismissRequest = chiudi,
            title = { Text("Nuova persona") },
            text = { OutlinedTextField(nuovoNome!!, { nuovoNome = it }, singleLine = true, placeholder = { Text("Nome") }) },
            confirmButton = {
                TextButton({ if (nuovoNome!!.isNotBlank()) { vm.nuovaPersonaConFoto(lista, nuovoNome!!); chiudi(); fatto() } }) { Text("Crea") }
            },
            dismissButton = { TextButton(chiudi) { Text("Annulla") } },
        )
    } else {
        DialogoScegliPersona("Aggiungi $n a…", persone.filter { it.nome != null }, null, emptyMap(), chiudi,
            extra = {
                Text("Anche se il volto non si vede: la foto comparirà nel gruppo e nelle ricerche per nome.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                TextButton({ nuovoNome = "" }) { Text("+ Nuova persona") }
            }) { p -> vm.associa(lista, p); chiudi(); fatto() }
    }
}

/** Età del volto in questa foto: stima attuale e fascia inseribile a mano */
@Composable
fun SezioneEtaVolto(vm: AppVM, voltoId: Long) {
    val foto by vm.foto.collectAsStateWithLifecycle()
    val attr = remember(foto, voltoId) { foto.firstNotNullOfOrNull { f -> f.attr.firstOrNull { it.id == voltoId } } }
    var manuale by remember(voltoId) { mutableStateOf<Pair<Float, Float>?>(null) }
    var testo by remember(voltoId) { mutableStateOf("") }
    LaunchedEffect(voltoId, foto) {
        manuale = vm.etaVolto(voltoId)
        testo = manuale?.let { (a, b) -> if (a == b) "${a.toInt()}" else "${a.toInt()}-${b.toInt()}" } ?: ""
    }
    val letta = Eta.leggiFascia(testo)
    var sesso by remember(voltoId) { mutableStateOf<Float?>(null) }
    LaunchedEffect(voltoId, foto) { sesso = vm.sessoVolto(voltoId) }
    Column(Modifier.padding(bottom = 8.dp)) {
        Text("Sesso in questa foto", fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((v, n) in listOf(null to "Auto", 1f to "Uomo", 0f to "Donna"))
                FilterChip(sesso == v, { sesso = v; vm.impostaSessoVolto(voltoId, v) }, label = { Text(n) })
        }
        attr?.let { a -> if (sesso == null) Text("Stima: " + (if (a.maschio > 0.6f) "uomo" else if (a.maschio < 0.4f) "donna" else "incerto") +
            ". Per tutto il gruppo usa «Sesso» nella scheda della persona.", style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(8.dp))
        Text("Età in questa foto", fontWeight = FontWeight.Bold)
        Text(attr?.let { Eta.fascia(it.etaMin, it.etaMax, it.fonte) } ?: "Non stimata", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(testo, { testo = it }, Modifier.width(130.dp), singleLine = true, label = { Text("es. 30-40") },
                isError = testo.isNotBlank() && letta == null,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone))
            TextButton({ letta?.let { (a, b) -> vm.impostaEtaVolto(voltoId, a, b) } }, enabled = letta != null) { Text("Salva") }
            if (manuale != null) TextButton({ vm.impostaEtaVolto(voltoId, null, null); testo = "" }) { Text("Togli") }
        }
        Text("Utile se la data della foto non è quella dello scatto. Con la data di nascita della persona (nella sua scheda) le età diventano esatte.",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun DialogoNascita(attuale: String?, chiudi: () -> Unit, salva: (String?) -> Unit) {
    var t by remember { mutableStateOf(attuale ?: "") }
    val ok = t.isBlank() || Eta.nascitaMs(t) != null
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Data di nascita") },
        text = {
            Column {
                OutlinedTextField(t, { t = it }, singleLine = true, label = { Text("Anno o data (es. 1975 o 12/04/1975)") }, isError = !ok,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone))
                Spacer(Modifier.height(6.dp))
                Text("Le età in tutte le foto con data di scatto diventano esatte. Resta sul telefono, non viene inviata da nessuna parte.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ salva(t.trim().ifBlank { null }); chiudi() }, enabled = ok) { Text("Salva") } },
        dismissButton = { Row { if (attuale != null) TextButton({ salva(null); chiudi() }) { Text("Togli") }; TextButton(chiudi) { Text("Annulla") } } },
    )
}

fun descriviVolto(a: VoltoAttr, persone: List<Persona>): String {
    val nome = persone.firstOrNull { it.id == a.persona }?.nome
    val chi = when {
        a.eta < 12 -> if (a.maschio > 0.6f) "bambino" else if (a.maschio < 0.4f) "bambina" else "bambino/a"
        a.eta < 30 -> if (a.maschio > 0.6f) "ragazzo" else if (a.maschio < 0.4f) "ragazza" else "giovane"
        a.eta >= 60 -> if (a.maschio > 0.6f) "uomo anziano" else if (a.maschio < 0.4f) "donna anziana" else "persona anziana"
        else -> if (a.maschio > 0.6f) "uomo" else if (a.maschio < 0.4f) "donna" else "persona"
    }
    val parti = mutableListOf((nome?.let { "$it, " } ?: "") + "$chi, " + Eta.fascia(a.etaMin, a.etaMax, a.fonte))
    a.capelli?.let { parti += "capelli " + mapOf("nero" to "neri", "castano" to "castani", "biondo" to "biondi", "rosso" to "rossi", "grigio" to "grigi/bianchi")[it] }
    if (a.abiti != null || a.capo != null) parti += "abiti: " + listOfNotNull(a.capo, a.abiti).joinToString(" ")
    return parti.joinToString(", ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DialogoEtichette(f: FotoIdx, chiudi: () -> Unit, salva: (List<String>, Set<String>) -> Unit) {
    var manuali by remember(f.id) { mutableStateOf(f.manuali) }
    var rimosse by remember(f.id) { mutableStateOf(f.rimosse) }
    val automatiche = remember(f.id) { (f.etichette.keys + f.rimosse).sortedBy { Dizionario.italiano(it) } }
    var nuova by remember { mutableStateOf("") }
    fun aggiungi() { val t = nuova.trim(); if (t.isNotEmpty() && t !in manuali) manuali = manuali + t; nuova = "" }
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Etichette della foto") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Aggiungi le tue", fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(nuova, { nuova = it }, Modifier.weight(1f), singleLine = true,
                        placeholder = { Text("es. Sardegna 2023") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { aggiungi() }))
                    TextButton(::aggiungi) { Text("Aggiungi") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in manuali) InputChip(true, { manuali = manuali - m }, label = { Text(m) },
                        trailingIcon = { Icon(Icons.Default.Close, "Togli", Modifier.size(16.dp)) })
                }
                Spacer(Modifier.height(12.dp))
                Text("Trovate in automatico", fontWeight = FontWeight.Bold)
                Text("Tocca per togliere o rimettere.", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (e in automatiche) {
                        val attiva = e !in rimosse
                        FilterChip(attiva, { rimosse = if (attiva) rimosse + e else rimosse - e },
                            label = { Text(Dizionario.italiano(e)) },
                            trailingIcon = { if (attiva) Icon(Icons.Default.Close, "Togli", Modifier.size(16.dp)) })
                    }
                }
                if (automatiche.isEmpty()) Text("Nessuna.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ aggiungi(); salva(manuali, rimosse); chiudi() }) { Text("Salva") } },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } },
    )
}

// ---------------------------------------------------------------- PERSONE

private object CacheVolti { val lru = LruCache<Long, ImageBitmap>(300) }
fun svuotaCacheVolti() = CacheVolti.lru.evictAll()

/**
 * Miniatura del volto: prima dall'archivio dell'app (resta visibile anche con il disco scollegato), altrimenti
 * ritagliata dalla foto e salvata nell'archivio (piccolo JPEG, solo per i volti già mostrati almeno una volta).
 */
private fun caricaVolto(ctx: Context, voltoId: Long, uri: Uri, pl: Float, pt: Float, pr: Float, pb: Float): ImageBitmap? {
    val f = java.io.File(java.io.File(ctx.filesDir, "volti").apply { mkdirs() }, "$voltoId.jpg")
    if (voltoId > 0 && f.exists()) android.graphics.BitmapFactory.decodeFile(f.path)?.let { return it.asImageBitmap() }
    val img = ritagliaVolto(ctx, uri, pl, pt, pr, pb) ?: return null
    if (voltoId > 0) runCatching {
        val b = img.asAndroidBitmap()
        val piccolo = Bitmap.createScaledBitmap(b, 120, 120 * b.height / b.width, true)
        f.outputStream().use { piccolo.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        if (piccolo !== b) piccolo.recycle()
    }
    return img
}

private fun ritagliaVolto(ctx: Context, uri: Uri, pl: Float, pt: Float, pr: Float, pb: Float): ImageBitmap? {
    val bw = max(pr - pl, 0.02f)
    val lato = (240f / bw).toInt().coerceIn(240, 2048)
    val bmp = caricaBitmap(ctx, uri, lato)
    val w = bmp.width; val h = bmp.height
    val mx = (pr - pl) * 0.2f; val my = (pb - pt) * 0.2f
    val l = (max(0f, pl - mx) * w).toInt(); val t = (max(0f, pt - my) * h).toInt()
    val r = (min(1f, pr + mx) * w).toInt(); val b = (min(1f, pb + my) * h).toInt()
    if (r - l < 2 || b - t < 2) return null
    val crop = Bitmap.createBitmap(bmp, l, t, r - l, b - t)
    val out = Bitmap.createScaledBitmap(crop, 200, 200 * (b - t) / (r - l), true)
    if (crop !== bmp) bmp.recycle()
    return out.asImageBitmap()
}

/** Miniatura rotonda di un volto (voltoId è la chiave della cache) */
@Composable
fun VoltoMini(voltoId: Long, uri: Uri, l: Float, t: Float, r: Float, b: Float, dim: Dp) {
    val ctx = LocalContext.current
    var img by remember(voltoId) { mutableStateOf(CacheVolti.lru.get(voltoId)) }
    LaunchedEffect(voltoId) {
        if (img == null && voltoId > 0) {
            img = withContext(Dispatchers.IO) { runCatching { caricaVolto(ctx, voltoId, uri, l, t, r, b) }.getOrNull() }
            img?.let { CacheVolti.lru.put(voltoId, it) }
        }
    }
    Box(Modifier.size(dim).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val i = img
        if (i != null) Image(i, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Default.Person, null)
    }
}

@Composable
fun VoltoMini(p: Persona, dim: Dp) = VoltoMini(p.coverVolto, p.coverUri, p.l, p.t, p.r, p.b, dim)

/** Elenco persone con ricerca per nome e suggerimenti per somiglianza */
@Composable
fun DialogoScegliPersona(
    titolo: String, persone: List<Persona>, escludi: Long?, simili: Map<Long, Float>,
    chiudi: () -> Unit, extra: (@Composable () -> Unit)? = null, scegli: (Persona) -> Unit,
) {
    var cerca by remember { mutableStateOf("") }
    val q = Testo.normalizza(cerca)
    val altre = persone.filter { it.id != escludi && (it.nome != null || it.foto >= 2) }
    val trovate = if (q.isEmpty()) emptyList() else altre.filter { o -> o.nome?.let { Testo.normalizza(it).contains(q) } == true }
    val suggerite = altre.filter { (simili[it.id] ?: 0f) >= 0.35f }.sortedByDescending { simili[it.id] }.take(6)
    val nominate = altre.filter { it.nome != null }.sortedBy { Testo.normalizza(it.nome!!) }
    val senzaNome = altre.filter { it.nome == null }.sortedByDescending { simili[it.id] ?: 0f }
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text(titolo) },
        text = {
            Column {
                OutlinedTextField(cerca, { cerca = it }, Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Cerca un nome") }, leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = { if (cerca.isNotEmpty()) IconButton({ cerca = "" }) { Icon(Icons.Default.Close, "Cancella") } })
                extra?.invoke()
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    fun sezione(t: String, lista: List<Persona>, chiave: String) {
                        if (lista.isEmpty()) return
                        item(key = "t$chiave") {
                            Text(t, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                        }
                        items(lista, key = { "$chiave${it.id}" }) { o -> RigaPersona(o, simili[o.id]) { scegli(o) } }
                    }
                    if (q.isNotEmpty()) {
                        sezione("Risultati", trovate, "r")
                        if (trovate.isEmpty()) item { Text("Nessun nome trovato.", Modifier.padding(8.dp)) }
                    } else {
                        sezione("Più somiglianti", suggerite, "s")
                        sezione("Con nome (A-Z)", nominate, "n")
                        sezione("Senza nome", senzaNome, "x")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(chiudi) { Text("Annulla") } },
    )
}

@Composable
fun SchermataPersone(vm: AppVM, apri: (Long) -> Unit) {
    val persone by vm.persone.collectAsStateWithLifecycle()
    val foto by vm.foto.collectAsStateWithLifecycle()
    val av by vm.avanzamento.collectAsStateWithLifecycle()
    val tutte = vm.tuttePersone; val cerca = vm.cercaPersone; val conNome = vm.conNomePersone; val filtri = vm.filtriPersone
    var pannello by remember { mutableStateOf(false) }
    var menuOrdine by remember { mutableStateOf(false) }
    val profili = remember(foto) { profiliPersone(foto) }
    val q = Testo.normalizza(cerca)
    val cerchia = vm.cerchiaPersone
    val cerchie = remember(persone) { persone.flatMap { it.cerchie }.groupingBy { it }.eachCount().toSortedMap(String.CASE_INSENSITIVE_ORDER) }
    var menuCerchie by remember { mutableStateOf(false) }
    var gestisci by remember { mutableStateOf(false) }
    val visibili = remember(persone, foto, cerca, conNome, tutte, filtri, vm.ordinePersone, profili, cerchia) {
        ordinaPersone(persone.filter { tutte || (!it.nascosta && (it.nome != null || it.foto >= 2)) }
            .filter { cerchia == null || (if (cerchia.isEmpty()) it.cerchie.isEmpty() else cerchia in it.cerchie) }
            .filter { q.isEmpty() || it.nome?.let { n -> Testo.normalizza(n).contains(q) } == true || it.social.any { s -> Testo.normalizza(s).contains(q) } }
            .filter { conNome == null || (it.nome != null) == conNome }
            .filter { p -> filtri.attivi == 0 || profili[p.id]?.let { filtri.okVolto(it) } == true }, vm.ordinePersone, foto, profili)
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text("Persone", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp))
        Text(
            "Volti raggruppati automaticamente. Tocca un gruppo per dargli un nome: poi potrai cercarlo nella scheda Cerca.",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp, 4.dp)
        )
        OutlinedTextField(cerca, { vm.cercaPersone = it }, Modifier.fillMaxWidth().padding(12.dp, 4.dp), singleLine = true,
            placeholder = { Text("Cerca un nome") }, leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (cerca.isNotEmpty()) IconButton({ vm.cercaPersone = "" }) { Icon(Icons.Default.Close, "Cancella") } })
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Box {
                    FilterChip(vm.ordinePersone != "predefinito", { menuOrdine = true },
                        label = { Text("Ordina: " + (ORDINI_PERSONE.firstOrNull { it.first == vm.ordinePersone }?.second ?: "")) })
                    DropdownMenu(menuOrdine, { menuOrdine = false }) {
                        for ((k, n) in ORDINI_PERSONE) DropdownMenuItem({ Text(n) }, { vm.cambiaOrdinePersone(k); menuOrdine = false })
                    }
                }
            }
            item {
                Box {
                    FilterChip(cerchia != null || vm.divisePerCerchia, { menuCerchie = true },
                        label = { Text(when { cerchia == null && vm.divisePerCerchia -> "Divise per gruppo"; cerchia == null -> "Gruppo: tutti"; cerchia.isEmpty() -> "Senza gruppo"; else -> cerchia }) },
                        trailingIcon = { if (cerchia != null || vm.divisePerCerchia) Icon(Icons.Default.Close, "Togli", Modifier.size(16.dp).clickable { vm.cerchiaPersone = null; vm.divisePerCerchia = false }) })
                    DropdownMenu(menuCerchie, { menuCerchie = false }) {
                        DropdownMenuItem({ Text("Tutte, in un unico elenco") }, { vm.cerchiaPersone = null; vm.divisePerCerchia = false; menuCerchie = false })
                        DropdownMenuItem({ Text("Tutte, divise per gruppo") }, { vm.cerchiaPersone = null; vm.divisePerCerchia = true; menuCerchie = false })
                        HorizontalDivider()
                        for ((c, n) in cerchie) DropdownMenuItem({ Text("$c ($n)") }, { vm.cerchiaPersone = c; vm.divisePerCerchia = false; menuCerchie = false })
                        DropdownMenuItem({ Text("Senza gruppo") }, { vm.cerchiaPersone = ""; vm.divisePerCerchia = false; menuCerchie = false })
                        HorizontalDivider()
                        DropdownMenuItem({ Text("Gestisci gruppi…") }, { gestisci = true; menuCerchie = false })
                    }
                }
            }
            item { FilterChip(conNome == false, { vm.conNomePersone = if (conNome == false) null else false }, label = { Text("Senza nome") }) }
            item { FilterChip(conNome == true, { vm.conNomePersone = if (conNome == true) null else true }, label = { Text("Con nome") }) }
            item {
                FilterChip(filtri.attivi > 0, { pannello = true },
                    label = { Text(if (filtri.attivi > 0) descriviFiltri(filtri).joinToString(", ") { it.first } else "Sesso, età, capelli…") },
                    trailingIcon = { if (filtri.attivi > 0) Icon(Icons.Default.Close, "Togli", Modifier.size(16.dp).clickable { vm.filtriPersone = Filtri() }) })
            }
            item { FilterChip(tutte, { vm.tuttePersone = !tutte }, label = { Text("Anche volti singoli e nascosti") }) }
        }
        Text("${visibili.size} gruppi", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(16.dp, 4.dp))
        val ricalcolo by vm.ricalcolo.collectAsStateWithLifecycle()
        var riorganizza by remember { mutableStateOf(false) }
    var fuori by remember { mutableStateOf(false) }
        when {
            av.attivo && av.fase == "volti" || ricalcolo -> Row(Modifier.padding(16.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp)); Text("  Sto raggruppando i volti…")
            }
            av.attivo && av.fase == "volti_hd" && av.totale > 0 -> Column(Modifier.padding(16.dp, 4.dp)) {
                Text("Rianalisi volti in alta risoluzione: ${av.fatte} di ${av.totale}", style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { av.fatte / av.totale.toFloat() }, modifier = Modifier.fillMaxWidth())
            }
            else -> Row {
                TextButton({ riorganizza = true }, Modifier.padding(horizontal = 8.dp), enabled = !av.attivo) { Text("Riorganizza volti senza nome…") }
                TextButton({ fuori = true }) { Text("Setaccio volti") }
            }
        }
        if (fuori) DialogoFuoriGruppi(vm) { fuori = false }
        if (riorganizza) DialogoRiorganizza(vm) { riorganizza = false }
        if (visibili.isEmpty()) {
            Text(if (persone.isEmpty()) "Nessun gruppo ancora: i volti compaiono qui dopo l'indicizzazione." else "Nessun gruppo con questi filtri.",
                Modifier.padding(16.dp))
        }
        @Composable
        fun Scheda(p: Persona) {
            Column(
                Modifier.padding(6.dp).clickable { apri(p.id) },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                VoltoMini(p, 84.dp)
                Text(p.nome ?: "Senza nome", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (p.nome != null) FontWeight.Bold else FontWeight.Normal,
                    style = MaterialTheme.typography.bodyMedium)
                Text("${p.foto} foto" + if (p.nascosta) " · nascosta" else "", style = MaterialTheme.typography.bodySmall)
            }
        }
        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), state = vm.grigliaPersone, contentPadding = PaddingValues(8.dp)) {
            if (vm.divisePerCerchia && cerchia == null) {
                // una persona in più gruppi compare in ognuno: le chiavi includono il gruppo
                val sezioni = cerchie.keys.map { c -> c to visibili.filter { c in it.cerchie } } + ("Senza gruppo" to visibili.filter { it.cerchie.isEmpty() })
                for ((c, l) in sezioni) if (l.isNotEmpty()) {
                    item(key = "titolo|$c", span = { GridItemSpan(maxLineSpan) }) {
                        Text("$c · ${l.size}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp, 12.dp, 8.dp, 2.dp))
                    }
                    items(l, key = { "$c|${it.id}" }) { Scheda(it) }
                }
            } else items(visibili, key = { it.id }) { Scheda(it) }
        }
    }
    if (gestisci) DialogoGestisciCerchie(vm, persone, cerchie) { gestisci = false }
    if (pannello) DialogoFiltriPersona(filtri, { vm.filtriPersone = it }) { pannello = false }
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

/** Profilo medio di ogni gruppo (età mediana, sesso medio, capelli e abiti più frequenti) dai volti affidabili */
fun profiliPersone(foto: List<FotoIdx>): Map<Long, VoltoAttr> {
    val per = HashMap<Long, MutableList<VoltoAttr>>()
    for (f in foto) for (a in f.attr) if (a.persona > 0) per.getOrPut(a.persona) { mutableListOf() }.add(a)
    return per.mapValues { (id, l) ->
        val buoni = l.filter { it.affidabile }.ifEmpty { l }
        val eta = buoni.map { it.eta }.sorted().let { it[it.size / 2] }
        val maschio = buoni.map { it.maschio }.average().toFloat()
        val capelli = l.mapNotNull { it.capelli }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        VoltoAttr(id, eta, maschio, capelli, null, buoni.maxOf { it.area })
    }
}

@Composable
fun DialogoRiorganizza(vm: AppVM, chiudi: () -> Unit) {
    val ctx = LocalContext.current
    var soglia by remember { mutableFloatStateOf(Impostazioni.soglia(ctx)) }
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Riorganizza volti senza nome") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Le persone con nome e i volti che hai tolto a mano non vengono toccati.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                Text("Severità del riconoscimento", fontWeight = FontWeight.Bold)
                Slider(soglia, { soglia = it }, valueRange = 0.35f..0.75f)
                Row {
                    Text("Permissivo: unisce di più", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text("Severo: separa di più", style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(12.dp))
                Text("Veloce", fontWeight = FontWeight.Bold)
                Text("Riconfronta i volti senza nome con le persone che hai già nominato e ricompone i gruppi. Qualche secondo.",
                    style = MaterialTheme.typography.bodySmall)
                Button({ Impostazioni.setSoglia(ctx, soglia); vm.ricalcolaGruppi(); chiudi() }) { Text("Riorganizza ora") }
                Spacer(Modifier.height(12.dp))
                Text("Approfondita", fontWeight = FontWeight.Bold)
                Text("Riapre in alta risoluzione le foto con volti senza nome: trova anche volti piccoli o di sfondo e li riconosce meglio. " +
                    "Può richiedere parecchio tempo; continua in background con una notifica.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton({ Impostazioni.setSoglia(ctx, soglia); Indicizzatore.avvia(ctx, rianalisiVolti = true); chiudi() }) {
                    Text("Rianalizza in alta risoluzione")
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(chiudi) { Text("Chiudi") } },
    )
}

@Composable
fun DialogoFiltriPersona(iniziali: Filtri, applica: (Filtri) -> Unit, chiudi: () -> Unit) {
    var f by remember { mutableStateOf(iniziali) }
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Filtra i gruppi") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Valori stimati su tutti i volti del gruppo.", style = MaterialTheme.typography.bodySmall)
                Scelte("Sesso", listOf("donna" to "Donna", "uomo" to "Uomo"), f.sesso) { f = f.copy(sesso = it) }
                Scelte("Età", NOMI_ETA.toList(), f.eta) { f = f.copy(eta = it) }
                Scelte("Capelli", NOMI_CAPELLI.toList(), f.capelli) { f = f.copy(capelli = it) }
            }
        },
        confirmButton = { TextButton({ applica(f); chiudi() }) { Text("Applica") } },
        dismissButton = { TextButton({ applica(Filtri()); chiudi() }) { Text("Azzera") } },
    )
}

@Composable
fun RigaPersona(o: Persona, somiglianza: Float?, scegli: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = scegli).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        VoltoMini(o, 44.dp)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(o.nome ?: "Senza nome", fontWeight = if (o.nome != null) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${o.foto} foto" + (somiglianza?.takeIf { it > 0f }?.let { " · somiglianza ${(it * 100).toInt()}%" } ?: ""),
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun SchermataPersona(vm: AppVM, id: Long, apriFoto: (List<FotoIdx>, Int) -> Unit, indietro: () -> Unit) {
    val persone by vm.persone.collectAsStateWithLifecycle()
    val foto by vm.foto.collectAsStateWithLifecycle()
    val p = persone.firstOrNull { it.id == id }
    if (p == null) { LaunchedEffect(Unit) { indietro() }; return }
    // se l'elenco completo non è in memoria (app appena riaperta, memoria liberata) le sue foto si leggono dal database
    val proprie = remember(foto, id) { foto.filter { id in it.persone } }
    // le sue foto si rileggono sempre dal database dopo ogni modifica: l'elenco completo in memoria può essere
    // ancora in ricaricamento (o vecchio) subito dopo uno spostamento, e la persona sembrerebbe senza le foto nuove
    val versione by vm.versione.collectAsStateWithLifecycle()
    val daDb by produceState<List<FotoIdx>?>(null, id, versione, p.foto) { value = vm.fotoDiPersona(id) }
    val sue = remember(proprie, daDb) { vm.comprimiVideo(daDb ?: proprie) }
    // quante copie identiche ha ogni foto (unite o con la stessa impronta su altri dischi): «×N» sulle anteprime
    val copiePerFoto by produceState(emptyMap<Long, Int>(), id, versione, p.foto) {
        value = vm.identiche(vm.fotoIdPersona(id)).mapValues { it.value.size - 1 }.filterValues { it > 0 }
    }
    var dialogoNome by remember { mutableStateOf(false) }
    var dialogoUnisci by remember { mutableStateOf(false) }
    var unisciIn by remember { mutableStateOf<Persona?>(null) }
    var sel by remember(id) { mutableStateOf(setOf<Long>()) }
    fun tutteSel() = vm.espandi(sel, sue)
    var confermaTogli by remember { mutableStateOf(false) }
    var spostaIn by remember { mutableStateOf(false) }
    if (sel.isNotEmpty()) androidx.activity.compose.BackHandler { sel = emptySet() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(indietro) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") }
            VoltoMini(p, 48.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(p.nome ?: "Senza nome", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${sue.size} foto" + if (copiePerFoto.isNotEmpty()) " · ${copiePerFoto.size} con copie identiche (${copiePerFoto.values.sum()} file in più)" else "",
                    style = MaterialTheme.typography.bodySmall)
            }
            IconButton({ dialogoNome = true }) { Icon(Icons.Default.Edit, "Rinomina") }
        }
        if (p.social.isNotEmpty()) {
            val ctx = LocalContext.current
            Row(Modifier.padding(horizontal = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (s in p.social) AssistChip({ indirizzoSocial(s)?.let { u -> runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } } },
                    label = { Text(s, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
        }
        // altre persone con lo stesso nome: gli spostamenti possono essere finiti lì
        val omonimi = remember(persone, p.nome) {
            val n = p.nome?.let { Testo.normalizza(it).trim() }
            if (n.isNullOrEmpty()) emptyList() else persone.filter { it.id != p.id && it.nome != null && Testo.normalizza(it.nome).trim() == n }
        }
        for (o in omonimi) Card(Modifier.fillMaxWidth().padding(12.dp, 4.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
            Row(Modifier.padding(12.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                VoltoMini(o, 36.dp)
                Text("  C'è un'altra «${o.nome}» con ${o.foto} foto: forse una parte degli spostamenti è finita lì.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton({ vm.unisci(p.id, o.id) }) { Text("Unisci qui") }
            }
        }
        var dialogoNascita by remember { mutableStateOf(false) }
        if (dialogoNascita) DialogoNascita(p.nascita, { dialogoNascita = false }) { vm.impostaNascita(p.id, it) }
        Row(Modifier.padding(horizontal = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ dialogoNome = true }) { Text(if (p.nome == null) "Dai un nome" else "Rinomina") }
            OutlinedButton({ dialogoNascita = true }) { Text(p.nascita?.let { "Nato/a: $it" } ?: "Nascita…") }
            // un tocco cambia: automatico → uomo → donna → automatico
            OutlinedButton({ vm.impostaSesso(p.id, when (p.sesso) { null -> 1f; 1f -> 0f; else -> null }) }) {
                Text("Sesso: " + when (p.sesso) { null -> "auto"; 1f -> "uomo"; else -> "donna" })
            }
            var dialogoCerchie by remember { mutableStateOf(false) }
            OutlinedButton({ dialogoCerchie = true }) { Text(if (p.cerchie.isEmpty()) "Gruppi…" else "Gruppi: " + p.cerchie.joinToString(", "), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (dialogoCerchie) DialogoCerchiePersona(vm, p) { dialogoCerchie = false }
            var dialogoSocial by remember { mutableStateOf(false) }
            OutlinedButton({ dialogoSocial = true }) { Text(if (p.social.isEmpty()) "Social…" else "Social (${p.social.size})") }
            if (dialogoSocial) DialogoSocial(p.nome, p.social, { dialogoSocial = false }) { vm.impostaSocial(p.id, it) }
            var dialogoPercorsi by remember { mutableStateOf(false) }
            OutlinedButton({ dialogoPercorsi = true }) { Text("Dove sono / PDF…") }
            if (dialogoPercorsi) DialogoPercorsiPersona(vm, p) { dialogoPercorsi = false }
            OutlinedButton({ dialogoUnisci = true }) { Text("Unisci a…") }
            OutlinedButton({ vm.nascondi(p.id, !p.nascosta) }) { Text(if (p.nascosta) "Mostra" else "Nascondi") }
        }
        var proposte by remember { mutableStateOf(false) }
        Button({ proposte = true }, Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { Text("Trova altre foto di ${p.nome ?: "questa persona"}") }
        if (proposte) DialogoProposte(vm, p) { proposte = false }
        var verifica by remember { mutableStateOf(false) }
        OutlinedButton({ verifica = true }, Modifier.padding(horizontal = 12.dp)) { Text("Verifica le foto di ${p.nome ?: "questa persona"}") }
        if (verifica) DialogoVerifica(vm, p) { verifica = false }
        var simili by remember(p.id, persone.size) { mutableStateOf<Map<Long, Float>>(emptyMap()) }
        LaunchedEffect(p.id, persone.size) { simili = vm.somiglianze(p.id) }
        var daUnire by remember { mutableStateOf<Persona?>(null) }
        val candidati = persone.filter { it.id != p.id && it.nome == null && (simili[it.id] ?: 0f) >= 0.45f }
            .sortedByDescending { simili[it.id] }.take(12)
        if (candidati.isNotEmpty()) {
            Text("Potrebbe essere anche… (tocca per unire)", style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(16.dp, 8.dp, 16.dp, 2.dp))
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(candidati, key = { it.id }) { o ->
                    Column(Modifier.width(72.dp).clickable { daUnire = o }, horizontalAlignment = Alignment.CenterHorizontally) {
                        VoltoMini(o, 56.dp)
                        Text("${((simili[o.id] ?: 0f) * 100).toInt()}% · ${o.foto}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        daUnire?.let { o ->
            DialogoUnioneSelettiva(vm, foto, sorgente = o, destinazione = p,
                titolo = "È ${p.nome ?: "questa persona"}?",
                nota = "Gruppo senza nome, somiglianza ${((simili[o.id] ?: 0f) * 100).toInt()}%.") { daUnire = null }
        }
        if (sel.isEmpty()) {
            Text("Tieni premuta una foto sbagliata per selezionarla, poi toglila o spostala nella persona giusta.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp, 6.dp))
        } else {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton({ sel = emptySet() }) { Icon(Icons.Default.Close, "Annulla selezione") }
                Text("${sel.size}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                TextButton({ sel = sue.map { it.id }.toSet() }) { Text("Tutte") }
                if (sel.size == 1) TextButton({ vm.copertinaDaFoto(id, sel.first()); sel = emptySet() }) { Text("Copertina") }
                TextButton({ confermaTogli = true }) { Text("Togli") }
                Button({ spostaIn = true }) { Text("Sposta in…") }
            }
        }
        GrigliaFoto(sue, selezionate = sel, copie = copiePerFoto, onLongClick = { f -> sel = if (f.id in sel) sel - f.id else sel + f.id }) { i ->
            if (sel.isNotEmpty()) { val fid = sue[i].id; sel = if (fid in sel) sel - fid else sel + fid } else apriFoto(sue, i)
        }
    }

    if (dialogoNome) {
        var testo by remember { mutableStateOf(p.nome ?: "") }
        val q = Testo.normalizza(testo)
        val uguali = if (q.length < 2) emptyList() else
            persone.filter { it.id != p.id && it.nome != null && Testo.normalizza(it.nome).contains(q) }.take(5)
        AlertDialog(
            onDismissRequest = { dialogoNome = false },
            title = { Text("Nome della persona") },
            text = {
                Column {
                    OutlinedTextField(testo, { testo = it }, singleLine = true, placeholder = { Text("es. Mario") })
                    if (uguali.isNotEmpty()) {
                        Text("Esiste già? Tocca per unire questo gruppo:", style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp))
                        for (o in uguali) RigaPersona(o, null) { unisciIn = o; dialogoNome = false }
                    }
                }
            },
            confirmButton = { TextButton({ vm.rinomina(p.id, testo); dialogoNome = false }) { Text("Salva come nuovo nome") } },
            dismissButton = { TextButton({ dialogoNome = false }) { Text("Annulla") } },
        )
    }
    if (dialogoUnisci) {
        var simili by remember { mutableStateOf<Map<Long, Float>>(emptyMap()) }
        LaunchedEffect(p.id) { simili = vm.somiglianze(p.id) }
        DialogoScegliPersona("È la stessa persona di…", persone, p.id, simili, { dialogoUnisci = false }) { o ->
            unisciIn = o; dialogoUnisci = false
        }
    }
    unisciIn?.let { o ->
        DialogoUnioneSelettiva(vm, foto, sorgente = p, destinazione = o, titolo = "Unisci a «${o.nome ?: "gruppo senza nome"}»") { unisciIn = null }
    }
    if (confermaTogli) {
        val n = if (sel.size == 1) "questa foto" else "${sel.size} foto"
        AlertDialog(
            onDismissRequest = { confermaTogli = false },
            title = { Text("Non è ${p.nome ?: "questa persona"}?") },
            text = { Text("Tolgo $n dal gruppo. Se sai chi è, usa invece «Sposta in…».") },
            confirmButton = { TextButton({ vm.escludiFoto(tutteSel(), p.id); sel = emptySet(); confermaTogli = false }) { Text("Togli") } },
            dismissButton = { TextButton({ confermaTogli = false }) { Text("Annulla") } },
        )
    }
    if (spostaIn) {
        var simili by remember { mutableStateOf<Map<Long, Float>>(emptyMap()) }
        var nuovoNome by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(sel) { simili = vm.somiglianzeFoto(tutteSel(), p.id) }
        val n = if (sel.size == 1) "questa foto" else "${sel.size} foto"
        if (nuovoNome != null) AlertDialog(
            onDismissRequest = { spostaIn = false },
            title = { Text("Nuova persona") },
            text = { OutlinedTextField(nuovoNome!!, { nuovoNome = it }, singleLine = true, placeholder = { Text("Nome") }) },
            confirmButton = {
                TextButton({
                    if (nuovoNome!!.isNotBlank()) { vm.nuovaPersonaDaFoto(tutteSel(), p.id, nuovoNome!!); sel = emptySet(); spostaIn = false }
                }) { Text("Crea e sposta") }
            },
            dismissButton = { TextButton({ spostaIn = false }) { Text("Annulla") } },
        ) else DialogoScegliPersona("Sposta $n in…", persone, p.id, simili, { spostaIn = false },
            extra = { TextButton({ nuovoNome = "" }) { Text("+ Nuova persona") } }) { o ->
            vm.spostaFoto(tutteSel(), p.id, o); sel = emptySet(); spostaIn = false
        }
    }
}

/**
 * Unione con scelta delle foto: parte tutto selezionato, tocchi per togliere quelle che non c'entrano.
 * Se le lasci tutte unisce i gruppi; altrimenti sposta solo le scelte e le altre restano dove sono.
 */
@Composable
fun DialogoUnioneSelettiva(
    vm: AppVM, foto: List<FotoIdx>, sorgente: Persona, destinazione: Persona, titolo: String, nota: String? = null, chiudi: () -> Unit,
) {
    // le foto del gruppo si leggono dal database: l'elenco in memoria può essere vuoto (liberato) o vecchio
    val daDb by produceState<List<FotoIdx>?>(null, sorgente.id) { value = vm.fotoDiPersona(sorgente.id) }
    val sue = remember(foto, daDb, sorgente.id) { vm.comprimiVideo(daDb ?: foto.filter { sorgente.id in it.persone }) }
    var scelte by remember(sorgente.id, daDb != null) { mutableStateOf(sue.map { it.id }.toSet()) }
    val tutte = scelte.size == sue.size
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text(titolo) },
        text = {
            Column {
                nota?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text("Tocca le foto per togliere quelle che non sono ${destinazione.nome ?: "questa persona"}: " +
                    "resteranno nel gruppo di partenza.", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (daDb == null) CircularProgressIndicator(Modifier.size(16.dp).padding(end = 6.dp))
                    Text(if (daDb == null && sue.isEmpty()) "Carico le foto…" else "${scelte.size} di ${sue.size}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    TextButton({ scelte = sue.map { it.id }.toSet() }, enabled = !tutte) { Text("Tutte") }
                    TextButton({ scelte = emptySet() }, enabled = scelte.isNotEmpty()) { Text("Nessuna") }
                }
                GrigliaFoto(sue, Modifier.heightIn(max = 380.dp), selezionate = scelte,
                    onLongClick = { f -> scelte = if (f.id in scelte) scelte - f.id else scelte + f.id }) { i ->
                    val fid = sue[i].id; scelte = if (fid in scelte) scelte - fid else scelte + fid
                }
            }
        },
        confirmButton = {
            TextButton({
                if (tutte) vm.unisci(destinazione.id, sorgente.id) else vm.spostaFoto(vm.espandi(scelte, sue), sorgente.id, destinazione)
                chiudi()
            }, enabled = daDb != null && scelte.isNotEmpty()) { Text(if (tutte) "Unisci tutto" else "Unisci ${scelte.size} foto") }
        },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } },
    )
}

/** Tutti i metadati EXIF e modifica dei principali (JPEG, PNG, WebP) */
@Composable
fun DialogoMetadati(vm: AppVM, f: FotoIdx, chiudi: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var gruppi by remember { mutableStateOf<List<Pair<String, List<Pair<String, String>>>>?>(null) }
    var m by remember { mutableStateOf(Metadati.Modificabili()) }
    var originali by remember { mutableStateOf(Metadati.Modificabili()) }
    var errore by remember { mutableStateOf<String?>(null) }
    var salvo by remember { mutableStateOf(false) }
    val modificabile = Metadati.modificabile(f)
    LaunchedEffect(f.id) {
        withContext(Dispatchers.IO) {
            gruppi = if (f.isVideo) emptyList() else Metadati.completi(ctx, f.uri, f.cartella)
            if (modificabile) Metadati.leggi(ctx, f).let { m = it; originali = it }
        }
    }
    fun scrivi() {
        salvo = true
        scope.launch {
            errore = withContext(Dispatchers.IO) {
                runCatching {
                    val data = Metadati.scrivi(ctx, f, m)
                    Db.get(ctx).aggiornaDopoMetadati(f.id, data, Metadati.modificata(ctx, f))
                    Db.get(ctx).salvaMeta(f.id, Metadati.meta(ctx, f.uri, f.cartella))
                }.exceptionOrNull()?.let { "Non salvato: ${it.message ?: it.javaClass.simpleName}" }
            }
            salvo = false
            if (errore == null) { vm.ricarica(); chiudi() }
        }
    }
    val permesso = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) scrivi() else errore = "Permesso di modifica non concesso"
    }
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Metadati") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                if (modificabile) {
                    Text("Si salva nel file stesso. Lascia vuoto un campo per toglierlo.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(m.data, { m = m.copy(data = it) }, label = { Text("Data e ora (aaaa-mm-gg hh:mm:ss)") }, singleLine = true)
                    OutlinedTextField(m.lat, { m = m.copy(lat = it) }, label = { Text("Latitudine") }, singleLine = true)
                    OutlinedTextField(m.lon, { m = m.copy(lon = it) }, label = { Text("Longitudine") }, singleLine = true)
                    m.lat.replace(',', '.').toDoubleOrNull()?.let { la -> m.lon.replace(',', '.').toDoubleOrNull()?.let { lo ->
                        Luoghi.descrizione(Luoghi.vicino(la, lo))?.let { Text("→ $it", style = MaterialTheme.typography.bodySmall) } } }
                    TextButton({ m = m.copy(lat = "", lon = "") }) { Text("Togli posizione") }
                    OutlinedTextField(m.descrizione, { m = m.copy(descrizione = it) }, label = { Text("Descrizione") })
                    OutlinedTextField(m.autore, { m = m.copy(autore = it) }, label = { Text("Autore") }, singleLine = true)
                    OutlinedTextField(m.copyright, { m = m.copy(copyright = it) }, label = { Text("Copyright") }, singleLine = true)
                    errore?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Button({
                        errore = Metadati.verifica(m)
                        if (errore == null) {
                            // foto della galleria: Android chiede all'utente il permesso di modificarla
                            val pi = if (f.cartella == null) runCatching { Operazioni.richiestaScrittura(ctx, listOf(f)) }.getOrNull() else null
                            if (pi != null) permesso.launch(IntentSenderRequest.Builder(pi.intentSender).build()) else scrivi()
                        }
                    }, enabled = !salvo && m != originali, modifier = Modifier.padding(vertical = 6.dp)) { Text(if (salvo) "Salvo…" else "Salva nel file") }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                } else if (!f.isVideo) Text("La modifica è disponibile per JPEG, PNG e WebP.", style = MaterialTheme.typography.bodySmall)
                val g = gruppi
                when {
                    g == null -> CircularProgressIndicator()
                    g.isEmpty() -> Text(if (f.isVideo) "Per i video sono mostrati solo i dati nei dettagli." else "Nessun metadato EXIF.")
                    else -> androidx.compose.foundation.text.selection.SelectionContainer {
                        Column {
                            for ((nome, tag) in g) {
                                Text(nome, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                                for ((k, v) in tag) Text("$k: $v", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(chiudi) { Text("Chiudi") } },
    )
}

// ---------------------------------------------------------------- INDICE

@Composable
fun CardVideo(vm: AppVM) {
    val ctx = LocalContext.current
    var video by remember { mutableStateOf(Impostazioni.video(ctx)) }
    var sempre by remember { mutableStateOf(Impostazioni.videoSempre(ctx)) }
    var permesso by remember { mutableStateOf(haPermessoVideo(ctx)) }
    val attesa by vm.videoInAttesa.collectAsStateWithLifecycle()
    val richiesta = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permesso = haPermessoVideo(ctx); if (permesso) Indicizzatore.avvia(ctx, sostituisci = true)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Analizza anche i video", fontWeight = FontWeight.Bold)
                    Text("Un fotogramma ogni pochi secondi, analizzato come una foto: trovi persone, oggetti e scene col minuto esatto.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(video, { video = it; Impostazioni.setVideo(ctx, it); if (it) Indicizzatore.avvia(ctx, sostituisci = true) })
            }
            if (video) {
                if (!permesso) {
                    Text("Serve il permesso di accesso ai video.", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
                    Button({
                        richiesta.launch(if (android.os.Build.VERSION.SDK_INT >= 34) arrayOf(android.Manifest.permission.READ_MEDIA_VIDEO, android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                            else arrayOf(android.Manifest.permission.READ_MEDIA_VIDEO))
                    }) { Text("Consenti l'accesso ai video") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Anche senza caricatore")
                        Text("Di norma i video vengono analizzati solo mentre il telefono è in carica, per non consumare la batteria.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(sempre, { sempre = it; Impostazioni.setVideoSempre(ctx, it); if (it) Indicizzatore.avvia(ctx, sostituisci = true) })
                }
                if (attesa > 0 && !sempre) Text("$attesa video in attesa: verranno analizzati da soli quando metti il telefono in carica.",
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
fun SchermataIndice(vm: AppVM, chiediPermessi: () -> Unit) {
    val ctx = LocalContext.current
    val av by vm.avanzamento.collectAsStateWithLifecycle()
    val (nFoto, nVolti, nPersone) = vm.conteggi.collectAsStateWithLifecycle().value
    val ricalcolo by vm.ricalcolo.collectAsStateWithLifecycle()
    var ocr by remember { mutableStateOf(Impostazioni.ocr(ctx)) }
    var soglia by remember { mutableFloatStateOf(Impostazioni.soglia(ctx)) }
    var confermaAzzera by remember { mutableStateOf(false) }
    val versione = remember { BuildConfig.VERSION_NAME }
    val cartelle by vm.cartelle.collectAsStateWithLifecycle()
    val sceltaCartella = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> u?.let { vm.aggiungiCartella(it) } }
    val esporta = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u -> u?.let { vm.esporta(it) } }
    val importa = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { vm.importa(it) } }

    LaunchedEffect(av.attivo) { vm.ricarica() }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Indice", style = MaterialTheme.typography.headlineSmall)

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                val nVideo by vm.nVideo.collectAsStateWithLifecycle()
                Text("Foto analizzate: $nFoto")
                if (nVideo > 0) Text("Video analizzati: $nVideo")
                Text("Volti trovati: $nVolti")
                Text("Persone riconosciute: $nPersone")
                val sv by produceState<Db.StatoVolti?>(null, nVolti, nPersone) { value = vm.statoVolti() }
                sv?.let { s ->
                    val tot = (s.conNome + s.inGruppi + s.liberi).coerceAtLeast(1)
                    Text("• con un nome: ${s.conNome} volti (${s.conNome * 100 / tot}%) in ${s.persone} persone", style = MaterialTheme.typography.bodySmall)
                    Text("• da riconoscere: ${s.inGruppi + s.liberi} volti — ${s.inGruppi} in ${s.gruppi} gruppi senza nome, ${s.liberi} non ancora raggruppati",
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    if (s.esclusi > 0) Text("• tolti dai gruppi o in foto doppie: ${s.esclusi}", style = MaterialTheme.typography.bodySmall)
                }
                val imp by produceState(emptyMap<String, Pair<Int, Int>>(), nFoto, av.attivo, av.fase) { value = vm.impronte() }
                if (imp.isNotEmpty()) {
                    val tot = imp.values.sumOf { it.first }; val con = imp.values.sumOf { it.second }
                    val gal = imp[""]
                    Text("Impronte dei file (per riconoscere le foto spostate): $con di $tot" + if (tot > 0) " (${con * 100L / tot}%)" else "",
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    gal?.let { (t, i) -> Text("• galleria del telefono: $i di $t", style = MaterialTheme.typography.bodySmall) }
                    if (imp.size > 1) Text("• dischi e cartelle: ${imp.filterKeys { it.isNotEmpty() }.values.sumOf { it.second }} di ${imp.filterKeys { it.isNotEmpty() }.values.sumOf { it.first }} (dettaglio per unità in «Cartelle e unità esterne»)",
                        style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                when {
                    av.attivo && av.fase == "volti" -> { Text("Raggruppo i volti…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    av.attivo && av.fase == "volti_hd" && av.totale > 0 -> {
                        Text("Rianalisi volti in alta risoluzione: ${av.fatte} di ${av.totale}")
                        LinearProgressIndicator(progress = { av.fatte / av.totale.toFloat() }, modifier = Modifier.fillMaxWidth())
                    }
                    av.attivo && av.fase == "completamento" && av.totale > 0 -> {
                        Text("Ricalcolo età e abiti delle persone: ${av.fatte} di ${av.totale}")
                        LinearProgressIndicator(progress = { av.fatte / av.totale.toFloat() }, modifier = Modifier.fillMaxWidth())
                    }
                    av.attivo && av.fase == "impronte" -> {
                        Text("Calcolo le impronte dei file (per riconoscere le foto spostate senza rianalizzarle)… ${av.fatte} di ${av.totale}")
                        LinearProgressIndicator({ if (av.totale > 0) av.fatte / av.totale.toFloat() else 0f }, Modifier.fillMaxWidth())
                    }
                    av.attivo && av.fase == "metadati" -> { Text("Leggo i metadati (fotocamera, posizione, data di scatto)… ${av.fatte} di ${av.totale}"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    av.attivo && av.fase == "portatile" -> { Text("Salvo l'indice sul disco per il PC…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    av.attivo && av.fase == "video" && av.totale > 0 -> {
                        Text("Analisi video ${av.fatte + 1} di ${av.totale}")
                        LinearProgressIndicator(progress = { av.fatte / av.totale.toFloat() }, modifier = Modifier.fillMaxWidth())
                    }
                    av.attivo && av.totale > 0 -> {
                        Text("Analisi foto ${av.fatte} di ${av.totale}" + (if (av.prima > 0) " (altre ${av.prima} già fatte e salvate)" else ""))
                        LinearProgressIndicator(progress = { av.fatte / av.totale.toFloat() }, modifier = Modifier.fillMaxWidth())
                    }
                    av.attivo -> {
                        Text(if (av.fase == "lettura" && av.fatte > 0) "Lettura della galleria… ${av.fatte} file trovati" else "Lettura della galleria…")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    else -> Text("Indice aggiornato. Le foto nuove vengono analizzate ogni volta che apri l'app.")
                }
                if (av.attivo) av.restanteMs?.let { ms ->
                    Text("Manca " + Stimatore.testo(ms) + (if (av.fase == "analisi") ". Poi alcune fasi più brevi (raggruppamento volti, metadati${if (Impostazioni.video(ctx)) ", video" else ""})." else ""),
                        style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                } ?: run { if (av.attivo && av.totale > 0) Text("Calcolo il tempo che manca…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (av.attivo) OutlinedButton({ Indicizzatore.ferma(ctx) }) { Text("Ferma") }
                    else Button({ Indicizzatore.avvia(ctx, rileggi = true) }) { Text("Aggiorna indice") }
                }
                Text("La prima analisi può durare a lungo (circa 2-4 foto al secondo): continua anche a schermo spento, con una notifica.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
        }

        CardVideo(vm)

        CardBatteria()

        CardDoppioni(vm)

        CardMemoria(vm)
        CardSpazio()

        CardErrori(av.attivo)

        if (accessoParziale(ctx)) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Accesso limitato ad alcune foto", fontWeight = FontWeight.Bold)
                    Text("Hai concesso solo alcune foto: l'app cerca solo tra quelle.")
                    TextButton(chiediPermessi) { Text("Cambia accesso") }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Leggi il testo nelle foto", fontWeight = FontWeight.Bold)
                        Text("Permette di cercare parole scritte (scontrini, cartelli, documenti). Rende l'analisi un po' più lenta.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(ocr, { ocr = it; Impostazioni.setOcr(ctx, it) })
                }
                Text("Vale per le foto analizzate da qui in avanti.", style = MaterialTheme.typography.bodySmall)
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Raggruppamento volti", fontWeight = FontWeight.Bold)
                Text("Se persone diverse finiscono nello stesso gruppo, sposta verso «Severo». Se la stessa persona è divisa in tanti gruppi, verso «Permissivo».",
                    style = MaterialTheme.typography.bodySmall)
                Slider(soglia, { soglia = it }, valueRange = 0.35f..0.75f,
                    onValueChangeFinished = { Impostazioni.setSoglia(ctx, soglia) })
                Row { Text("Permissivo", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)); Text("Severo", style = MaterialTheme.typography.bodySmall) }
                Button({ vm.ricalcolaGruppi() }, enabled = !ricalcolo && !av.attivo) {
                    Text(if (ricalcolo) "Ricalcolo in corso…" else "Ricalcola gruppi")
                }
                Text("I gruppi a cui hai dato un nome vengono mantenuti.", style = MaterialTheme.typography.bodySmall)
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Cartelle e unità esterne", fontWeight = FontWeight.Bold)
                BannerUnita(vm, inIndice = true)
                Text("La galleria (memoria interna e scheda SD) è già inclusa. Qui puoi aggiungere chiavette e dischi USB-C o altre cartelle: quando li ricolleghi, le foto nuove vengono cercate da sole.",
                    style = MaterialTheme.typography.bodySmall)
                val collegate = remember(cartelle) { Unita.uuidCollegati(ctx) }
                val perCartella by produceState(emptyMap<String, Int>(), cartelle) { value = vm.fotoPerCartella() }
                val imp by produceState(emptyMap<String, Pair<Int, Int>>(), cartelle, av.attivo) { value = vm.impronte() }
                var daTogliere by remember { mutableStateOf<String?>(null) }
                daTogliere?.let { t ->
                    AlertDialog(onDismissRequest = { daTogliere = null }, title = { Text("Togliere ${nomeCartella(t)}?") },
                        text = { Text("Vengono tolte dall'indice anche le ${perCartella[t] ?: 0} foto analizzate di questa unità: riaggiungendola andrebbero rianalizzate (o riprese dall'indice del PC, se c'è). Le foto sul disco non vengono toccate.") },
                        confirmButton = { TextButton({ vm.rimuoviCartella(t); daTogliere = null }) { Text("Togli", color = MaterialTheme.colorScheme.error) } },
                        dismissButton = { TextButton({ daTogliere = null }) { Text("Annulla") } })
                }
                for (c in cartelle) OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val uuid = Unita.uuidDi(c)
                    val scollegata = uuid != null && uuid != "primary" && uuid != "home" && uuid !in collegate
                    Column(Modifier.weight(1f)) {
                        Text(nomeCartella(c) + if (scollegata) "  (scollegata)" else "  (collegata)", style = MaterialTheme.typography.bodyMedium)
                        // stesso nome per più unità (es. dischi uguali o partizioni): l'identificativo del volume e le foto le distinguono
                        Text(listOfNotNull(uuid?.takeIf { it != "primary" && it != "home" }?.let { "ID unità $it" }, "${perCartella[c] ?: 0} foto indicizzate",
                            imp[c]?.let { (t, i) -> if (i >= t) "impronte complete" else "impronte $i di $t" + if (scollegata) " (si calcolano quando la ricolleghi)" else "" })
                            .joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        var port by remember(c) { mutableStateOf(Portatile.attivo(ctx, c)) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(port, { port = it; Portatile.setAttivo(ctx, c, it); if (it) Indicizzatore.avvia(ctx, sostituisci = true) }, Modifier.scale(0.8f))
                            Text("Salva l'indice sul disco per il PC", style = MaterialTheme.typography.bodySmall)
                        }
                        Portatile.errore(ctx, c)?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            TextButton({ sceltaCartella.launch(android.net.Uri.parse(c)) }) { Text("Dai il permesso") }
                        }
                    }
                    IconButton({ daTogliere = c }) { Icon(Icons.Default.Close, "Rimuovi") }
                } }
                if (cartelle.isNotEmpty()) Text("Se sul disco c'è l'indice salvato da Cerca Foto per Windows (cartella nascosta .cercafoto), le foto già analizzate dal PC " +
                    "vengono riprese senza rianalizzarle" + (if (Portatile.usate(ctx) > 0) ": nell'ultimo aggiornamento ${Portatile.usate(ctx)}." else ".") +
                    " Con l'interruttore acceso il telefono salva a sua volta l'indice per il PC.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton({ sceltaCartella.launch(null) }) { Text("Aggiungi cartella o unità esterna") }
                Text("Se scolleghi l'unità, le sue foto restano cercabili; per aprirle va ricollegata.", style = MaterialTheme.typography.bodySmall)
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Scambio con Cerca Foto per Windows", fontWeight = FontWeight.Bold)
                Text("Esporta un file con le persone a cui hai dato un nome e le tue correzioni (niente foto). " +
                    "Importandolo sull'altro dispositivo, le stesse persone vengono riconosciute anche lì. Funziona nei due sensi.",
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ esporta.launch("persone.cercafoto") }, enabled = !av.attivo) { Text("Esporta") }
                    OutlinedButton({ importa.launch(arrayOf("*/*")) }, enabled = !av.attivo) { Text("Importa") }
                }
            }
        }

        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(16.dp)) {
                Text("🔒 Privacy", fontWeight = FontWeight.Bold)
                Text("L'app non ha il permesso Internet: Android le impedisce di collegarsi alla rete. Foto, volti e indice restano solo su questo telefono e non vengono inclusi nei backup.")
                Text("Puoi verificarlo in Impostazioni › App › Cerca Foto › Autorizzazioni.", style = MaterialTheme.typography.bodySmall)
            }
        }

        OutlinedButton({ confermaAzzera = true }, enabled = !av.attivo) { Text("Rianalizza tutto da capo") }
        Text("Cerca Foto $versione · Pony10", style = MaterialTheme.typography.bodySmall)
        Text("Modelli: Google ML Kit (on-device), FaceNet (Apache 2.0). Luoghi: GeoNames (CC BY 4.0, geonames.org).", style = MaterialTheme.typography.bodySmall)
    }

    if (confermaAzzera) {
        AlertDialog(
            onDismissRequest = { confermaAzzera = false },
            title = { Text("Rianalizzare tutto?") },
            text = { Text("Cancello l'indice e rianalizzo tutte le foto. I nomi dati alle persone e le etichette aggiunte a mano andranno persi.") },
            confirmButton = { TextButton({ vm.azzeraEReindicizza(); confermaAzzera = false }) { Text("Rianalizza") } },
            dismissButton = { TextButton({ confermaAzzera = false }) { Text("Annulla") } },
        )
    }
}


/** Registro locale degli errori dell'analisi: si può copiare per segnalarlo */
@Composable
private fun CardErrori(attivo: Boolean) {
    val ctx = LocalContext.current
    var testo by remember { mutableStateOf("") }
    var saltati by remember { mutableStateOf(0) }
    var aperto by remember { mutableStateOf(false) }
    LaunchedEffect(attivo) { testo = Registro.leggi(ctx); saltati = Registro.saltati(ctx) }
    if (testo.isBlank() && saltati == 0) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Registro errori", fontWeight = FontWeight.Bold)
            if (saltati > 0) Text("$saltati elementi saltati perché bloccavano l'analisi.", style = MaterialTheme.typography.bodySmall)
            val ultimo = testo.trim().split("\n\n").lastOrNull()?.lines()?.take(if (aperto) 400 else 3)?.joinToString("\n") ?: ""
            if (ultimo.isNotBlank()) Text(if (aperto) testo.trim().takeLast(20000) else ultimo, style = MaterialTheme.typography.bodySmall,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.padding(vertical = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ aperto = !aperto }) { Text(if (aperto) "Riduci" else "Mostra tutto") }
                TextButton({
                    ctx.getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText("Cerca Foto errori", testo))
                    android.widget.Toast.makeText(ctx, "Copiato", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("Copia") }
                TextButton({ Registro.cancella(ctx); testo = ""; saltati = 0 }) { Text("Cancella") }
            }
        }
    }
}


/** Se Android ottimizza la batteria per l'app, può sospenderla appena si passa a un'altra: invito a toglierla (resta tutto in locale) */
@Composable
private fun CardBatteria() {
    val ctx = LocalContext.current
    fun libera() = ctx.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    var ok by remember { mutableStateOf(libera()) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { ok = libera() }
    if (ok) return
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text("Analisi in secondo piano", fontWeight = FontWeight.Bold)
            Text("Android ottimizza la batteria per Cerca Foto: quando apri altre app può sospenderla e l'analisi riparte. " +
                "Consenti l'uso senza restrizioni (consuma batteria solo mentre analizza).", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({
                    runCatching {
                        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:" + ctx.packageName)))
                    }.onFailure { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
                }) { Text("Consenti") }
                TextButton({
                    runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))) }
                }) { Text("Impostazioni app") }
            }
        }
    }
}


/**
 * Volti non ancora assegnati o in gruppi senza nome che somigliano alla persona: si confermano (✓), si scartano (✗)
 * oppure, se sono di qualcun altro, si selezionano (anche più di uno) e si spostano in un'altra persona o in una nuova.
 * Gli scartati e gli spostati non vengono più proposti né raggruppati con lei.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DialogoProposte(vm: AppVM, p: Persona, chiudi: () -> Unit) {
    var nonVoltiD by remember { mutableStateOf(false) }
    val persone by vm.persone.collectAsStateWithLifecycle()
    var lista by remember { mutableStateOf<List<Db.Proposta>?>(null) }
    var giro by remember { mutableIntStateOf(0) }
    var confermate by remember { mutableIntStateOf(0) }
    var sel by remember { mutableStateOf(setOf<Long>()) }
    var scegli by remember { mutableStateOf(false) }
    var nuova by remember { mutableStateOf(false) }
    // allargamento progressivo: più ampiezza = volti meno simili; «anche scartati» ripropone quelli esclusi in passato
    var ampiezza by remember { mutableFloatStateOf(0f) }   // si parte stretti: sei tu ad allargare
    var massimo by remember { mutableIntStateOf(80) }
    var conScartati by remember { mutableStateOf(false) }
    LaunchedEffect(giro, massimo, conScartati) { lista = null; sel = emptySet(); lista = vm.proposte(p.id, ampiezza, massimo, conScartati) }
    var grande by remember { mutableStateOf<Db.Proposta?>(null) }
    fun togli(ids: Set<Long>) { lista = lista?.filter { it.voltoId !in ids }; sel = sel - ids }
    androidx.compose.ui.window.Dialog(chiudi, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = LocalMargineBasso.current)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(chiudi) { Icon(Icons.Default.Close, "Chiudi") }
                    Text("È ${p.nome ?: "questa persona"}?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                }
                if (sel.isEmpty()) Text("✓ la aggiunge, ✗ non la proporrà più. Se è di un'altra persona tieni premuto il volto (poi tocca gli altri) " +
                    "e spostali tutti insieme. Tocca un volto per vedere la foto intera.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp, 0.dp))
                else Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ sel = emptySet() }) { Icon(Icons.Default.Close, "Annulla selezione") }
                    Text("${sel.size}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    TextButton({ vm.confermaProposte(sel.toList(), p.id); confermate += sel.size; togli(sel) }) { Text("✓") }
                    TextButton({ nonVoltiD = true }) { Text("Non volti") }
                    TextButton({ nuova = true }) { Text("Nuova…") }
                    Button({ scegli = true }) { Text("Sposta in…") }
                }
                if (nonVoltiD) DialogoNonVolto(vm, sel.size, { nonVoltiD = false }) { c -> vm.nonVolti(sel.toList(), c); togli(sel); nonVoltiD = false }
                if (sel.isEmpty()) Column(Modifier.padding(horizontal = 16.dp)) {
                    Text("Ampiezza della ricerca: " + when { ampiezza < 0.25f -> "solo molto simili"; ampiezza < 0.55f -> "normale"; ampiezza < 0.8f -> "larga"; else -> "molto larga (più errori)" },
                        style = MaterialTheme.typography.labelMedium)
                    Slider(ampiezza, { ampiezza = it }, onValueChangeFinished = { giro++ }, steps = 9)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(conScartati, { conScartati = it })
                        Text("Riproponi anche i volti scartati o tolti dai gruppi", style = MaterialTheme.typography.bodySmall)
                    }
                }
                val l = lista
                when {
                    l == null -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp)); Text("  Cerco i volti simili…") }
                    l.isEmpty() -> Text((if (confermate > 0) "Fatto: $confermate foto aggiunte. Nessun'altra proposta." else "Nessun volto abbastanza simile da proporre.") +
                        if (ampiezza < 0.95f) " Prova ad allargare la ricerca." else "", Modifier.padding(16.dp))
                    else -> {
                        if (sel.isEmpty()) Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${l.size} di ${vm.totaleProposte} trovate" + if (confermate > 0) " · $confermate aggiunte" else "", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
                            TextButton({ vm.confermaProposte(l.map { it.voltoId }, p.id); confermate += l.size; giro++ }) { Text("Tutte ✓") }
                            TextButton({ giro++ }) { Text("Aggiorna") }
                            if (l.size >= massimo) TextButton({ massimo += 80 }) { Text("Altre 80") }
                        }
                        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp)) {
                            items(l, key = { it.voltoId }) { x ->
                                val scelto = x.voltoId in sel
                                Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(Modifier.combinedClickable(
                                        onClick = { if (sel.isNotEmpty()) sel = if (scelto) sel - x.voltoId else sel + x.voltoId else grande = x },
                                        onLongClick = { sel = if (scelto) sel - x.voltoId else sel + x.voltoId })) {
                                        VoltoMini(x.voltoId, x.uri, x.l, x.t, x.r, x.b, 84.dp)
                                        if (scelto) Box(Modifier.size(84.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.CheckCircle, null, tint = Color.White)
                                        }
                                    }
                                    Text("${(x.sim * 100).toInt()}%" + (if (x.scartato) " · scartato" else if (x.gruppo == 0L) " · libero" else ""),
                                        style = MaterialTheme.typography.bodySmall, color = if (x.scartato) MaterialTheme.colorScheme.error else Color.Unspecified)
                                    if (!x.raggiungibile) Text("disco scollegato", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                    if (sel.isEmpty()) Row {
                                        IconButton({ vm.confermaProposte(listOf(x.voltoId), p.id); confermate++; togli(setOf(x.voltoId)) }) { Text("✓", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                                        IconButton({ vm.rifiutaProposta(x.voltoId, p.id); togli(setOf(x.voltoId)) }) { Text("✗", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    grande?.let { x ->
        AlertDialog(onDismissRequest = { grande = null },
            text = { coil.compose.AsyncImage(x.uri, null, Modifier.fillMaxWidth().heightIn(max = 480.dp), contentScale = ContentScale.Fit) },
            confirmButton = { TextButton({ vm.confermaProposte(listOf(x.voltoId), p.id); confermate++; togli(setOf(x.voltoId)); grande = null }) { Text("✓ È lei/lui") } },
            dismissButton = { Row {
                TextButton({ sel = setOf(x.voltoId); grande = null; scegli = true }) { Text("È un'altra…") }
                TextButton({ vm.rifiutaProposta(x.voltoId, p.id); togli(setOf(x.voltoId)); grande = null }) { Text("✗ No") }
            } })
    }
    if (scegli) DialogoScegliPersona("Di chi sono questi ${sel.size} volti?", persone, p.id, emptyMap(), { scegli = false },
        extra = { TextButton({ scegli = false; nuova = true }) { Text("Crea una nuova persona…") } }) { dest ->
        vm.spostaProposte(sel.toList(), dest.id, null, p.id); togli(sel); scegli = false
    }
    if (nuova) {
        var nome by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { nuova = false }, title = { Text("Nuova persona") },
            text = { OutlinedTextField(nome, { nome = it }, singleLine = true, label = { Text("Nome") }) },
            confirmButton = { TextButton({ vm.spostaProposte(sel.toList(), null, nome, p.id); togli(sel); nuova = false }, enabled = nome.isNotBlank() && sel.isNotEmpty()) { Text("Crea e sposta") } },
            dismissButton = { TextButton({ nuova = false }) { Text("Annulla") } })
    }
}


private fun dove(d: Db.Doppio) = (d.cartella?.let { nomeCartella(it) } ?: "Galleria del telefono") + " · " + listOf(d.album, d.nome).filter { it.isNotBlank() }.joinToString(" / ")

/** Copie unite a questa foto: dove sono e come separarle */
@Composable
fun DialogoCopie(vm: AppVM, f: FotoIdx, chiudi: () -> Unit) {
    var l by remember { mutableStateOf<List<Db.Doppio>>(emptyList()) }
    LaunchedEffect(f.id) { l = vm.copieDi(f.id) }
    AlertDialog(onDismissRequest = chiudi, title = { Text("Copie uguali") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Questa foto: ${f.album} / ${f.nome}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
            for (d in l) Text("• " + dove(d), style = MaterialTheme.typography.bodySmall)
            Text("I file restano dove sono: nell'app conta solo questa.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        } },
        confirmButton = { TextButton(chiudi) { Text("Chiudi") } },
        dismissButton = { TextButton({ vm.separaCopie(f.id); chiudi() }) { Text("Separa") } })
}

@Composable
private fun CardDoppioni(vm: AppVM) {
    var apri by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Foto doppie", fontWeight = FontWeight.Bold)
            Text("Cerca le foto uguali (sullo stesso disco o su dischi diversi) e decidi tu quali unire: i file restano dove sono, nell'app compare una foto sola.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ apri = true }, Modifier.padding(top = 6.dp)) { Text("Cerca doppioni") }
        }
    }
    if (apri) DialogoDoppioni(vm) { apri = false }
}

/** Gruppi di foto uguali da unire su scelta: si sceglie quale tenere come principale */
@Composable
fun DialogoDoppioni(vm: AppVM, chiudi: () -> Unit) {
    var gruppi by remember { mutableStateOf<List<List<Db.Doppio>>?>(null) }
    var avanz by remember { mutableStateOf(0 to 0) }
    val scelte = remember { mutableStateMapOf<Int, Long>() }
    var fatti by remember { mutableStateOf(setOf<Int>()) }
    LaunchedEffect(Unit) { gruppi = vm.doppioni { a, b -> avanz = a to b } }
    fun principaleDi(i: Int, g: List<Db.Doppio>) = scelte[i] ?: (g.firstOrNull { it.cartella == null } ?: g.first()).id
    androidx.compose.ui.window.Dialog(chiudi, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = LocalMargineBasso.current)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(chiudi) { Icon(Icons.Default.Close, "Chiudi") }
                    Text("Foto doppie", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                }
                val gg = gruppi
                when {
                    gg == null -> Column(Modifier.padding(16.dp)) {
                        Text("Confronto le foto con stessa data di scatto o stesso nome… ${avanz.first} di ${avanz.second}")
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                    gg.isEmpty() -> Text("Nessuna foto doppia trovata.", Modifier.padding(16.dp))
                    else -> {
                        val restanti = gg.indices.filter { it !in fatti }
                        Text("${restanti.size} gruppi di foto uguali. Tocca la foto da tenere come principale (bordo blu), poi «Unisci». " +
                            "Se non sono davvero uguali premi «Diverse»: non te le riproporrà.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp, 0.dp))
                        Row(Modifier.padding(horizontal = 8.dp)) {
                            TextButton({
                                for (i in restanti) { val g = gg[i]; val p = principaleDi(i, g); vm.unisciCopie(p, g.map { it.id } - p) }
                                fatti = fatti + restanti
                            }) { Text("Unisci tutti i ${restanti.size} gruppi") }
                        }
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(restanti, key = { it }) { i ->
                                val g = gg[i]; val p = principaleDi(i, g)
                                OutlinedCard(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(8.dp)) {
                                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            for (d in g) Column(Modifier.width(128.dp).clickable { scelte[i] = d.id }) {
                                                AsyncImage(ImageRequest.Builder(LocalContext.current).data(d.uri).size(300).build(), null, contentScale = ContentScale.Crop,
                                                    modifier = Modifier.size(128.dp).clip(RoundedCornerShape(6.dp))
                                                        .then(if (d.id == p) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier))
                                                Text(dove(d), style = MaterialTheme.typography.labelSmall, maxLines = 3)
                                            }
                                        }
                                        Row {
                                            Button({ vm.unisciCopie(p, g.map { it.id } - p); fatti = fatti + i }) { Text("Unisci") }
                                            Spacer(Modifier.width(8.dp))
                                            TextButton({ vm.segnaDiversi(g.map { it.id }); fatti = fatti + i }) { Text("Diverse") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


private fun dimensione(f: java.io.File): Long = if (!f.exists()) 0L else if (f.isFile) f.length() else (f.listFiles()?.sumOf { dimensione(it) } ?: 0L)
private fun mb(b: Long) = if (b >= 1L shl 30) String.format("%.1f GB", b / 1073741824.0) else String.format("%.0f MB", b / 1048576.0)

/** Quanto occupa l'app e cosa si può liberare senza perdere nulla */
@Composable
private fun CardSpazio() {
    val ctx = LocalContext.current
    var giro by remember { mutableIntStateOf(0) }
    val voci by produceState<List<Pair<String, Long>>?>(null, giro) {
        value = withContext(Dispatchers.IO) {
            val db = ctx.getDatabasePath("indice.db")
            listOf(
                "Indice (volti, etichette, testo, persone)" to (dimensione(db) + dimensione(java.io.File(db.path + "-wal")) + dimensione(java.io.File(db.path + "-journal"))),
                "Immagini dei momenti dei video" to dimensione(java.io.File(ctx.filesDir, "fotogrammi")),
                "Miniature dei volti" to dimensione(java.io.File(ctx.filesDir, "volti")),
                "Elenchi dei dischi salvati" to dimensione(java.io.File(ctx.filesDir, "elenchi")),
                "File temporanei" to dimensione(ctx.cacheDir),
            )
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Spazio occupato", fontWeight = FontWeight.Bold)
            val v = voci
            if (v == null) Text("Calcolo…", style = MaterialTheme.typography.bodySmall)
            else {
                for ((n, b) in v) Row { Text(n, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall); Text(mb(b), style = MaterialTheme.typography.bodySmall) }
                Text("Totale dati: ${mb(v.sumOf { it.second })}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
            Text("Miniature, elenchi e file temporanei si possono svuotare: vengono ricreati quando servono (le miniature solo con il disco collegato).",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            OutlinedButton({
                listOf(java.io.File(ctx.filesDir, "volti"), java.io.File(ctx.filesDir, "elenchi")).forEach { it.deleteRecursively() }
                ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                CacheVolti.lru.evictAll()
                giro++
            }, Modifier.padding(top = 4.dp)) { Text("Svuota") }
        }
    }
}


/**
 * Volti della persona che somigliano poco al resto del gruppo: si confermano (restano e non vengono più proposti),
 * si tolgono (tornano liberi e non verranno rimessi con lei) o si spostano in un'altra persona o in una nuova.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DialogoVerifica(vm: AppVM, p: Persona, chiudi: () -> Unit) {
    var nonVoltiD by remember { mutableStateOf(false) }
    val persone by vm.persone.collectAsStateWithLifecycle()
    var lista by remember { mutableStateOf<List<Db.Proposta>?>(null) }
    var giro by remember { mutableIntStateOf(0) }
    var tolte by remember { mutableIntStateOf(0) }
    var sel by remember { mutableStateOf(setOf<Long>()) }
    var scegli by remember { mutableStateOf(false) }
    var nuova by remember { mutableStateOf(false) }
    var rigore by remember { mutableFloatStateOf(0f) }   // si parte dai più diversi
    var quanti by remember { mutableIntStateOf(80) }
    var ancheConfermati by remember { mutableStateOf(false) }
    var grande by remember { mutableStateOf<Db.Proposta?>(null) }
    LaunchedEffect(giro, quanti, ancheConfermati) { lista = null; sel = emptySet(); lista = vm.dubbi(p.id, rigore, quanti, ancheConfermati) }
    fun via(ids: Set<Long>) { lista = lista?.filter { it.voltoId !in ids }; sel = sel - ids }
    androidx.compose.ui.window.Dialog(chiudi, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = LocalMargineBasso.current)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(chiudi) { Icon(Icons.Default.Close, "Chiudi") }
                    Text("Sono davvero ${p.nome ?: "questa persona"}?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                }
                if (sel.isEmpty()) {
                    Text("I volti del gruppo che somigliano meno agli altri, dal più diverso. ✗ lo toglie, ✓ conferma che è lei/lui (non te lo chiederà più). " +
                        "Tieni premuto per selezionarne più di uno e spostarli. Tocca un volto per la foto intera.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp, 0.dp))
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Text("Quali mostrare: " + when { rigore < 0.25f -> "solo i molto diversi"; rigore < 0.6f -> "anche i dubbi"; else -> "anche i abbastanza simili" },
                            style = MaterialTheme.typography.labelMedium)
                        Slider(rigore, { rigore = it }, onValueChangeFinished = { giro++ }, steps = 9)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(ancheConfermati, { ancheConfermati = it })
                            Text("Mostra anche quelli già confermati", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ sel = emptySet() }) { Icon(Icons.Default.Close, "Annulla selezione") }
                    Text("${sel.size}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    TextButton({ vm.togliVolti(sel.toList(), p.id); tolte += sel.size; via(sel) }) { Text("Togli", color = MaterialTheme.colorScheme.error) }
                    TextButton({ vm.confermaVolti(sel.toList(), p.id); via(sel) }) { Text("✓") }
                    TextButton({ nonVoltiD = true }) { Text("Non volti") }
                    TextButton({ nuova = true }) { Text("Nuova…") }
                    Button({ scegli = true }) { Text("Sposta in…") }
                }
                if (nonVoltiD) DialogoNonVolto(vm, sel.size, { nonVoltiD = false }) { c -> vm.nonVolti(sel.toList(), c); via(sel); nonVoltiD = false }
                val l = lista
                when {
                    l == null -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp)); Text("  Confronto i volti del gruppo…") }
                    l.isEmpty() -> Text((if (tolte > 0) "Fatto: $tolte volti tolti. " else "") + "Nessun volto dubbio a questo livello." +
                        if (rigore < 0.95f) " Sposta il cursore a destra per vedere anche quelli più simili." else "", Modifier.padding(16.dp))
                    else -> {
                        if (sel.isEmpty()) Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${l.size} di ${vm.totaleProposte} dubbi" + if (tolte > 0) " · $tolte tolti" else "", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
                            TextButton({ giro++ }) { Text("Aggiorna") }
                            if (l.size >= quanti) TextButton({ quanti += 80 }) { Text("Altri 80") }
                        }
                        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp)) {
                            items(l, key = { it.voltoId }) { x ->
                                val scelto = x.voltoId in sel
                                Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(Modifier.combinedClickable(
                                        onClick = { if (sel.isNotEmpty()) sel = if (scelto) sel - x.voltoId else sel + x.voltoId else grande = x },
                                        onLongClick = { sel = if (scelto) sel - x.voltoId else sel + x.voltoId })) {
                                        VoltoMini(x.voltoId, x.uri, x.l, x.t, x.r, x.b, 84.dp)
                                        if (scelto) Box(Modifier.size(84.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.CheckCircle, null, tint = Color.White)
                                        }
                                    }
                                    Text("${(x.sim * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                                    if (sel.isEmpty()) Row {
                                        IconButton({ vm.confermaVolti(listOf(x.voltoId), p.id); via(setOf(x.voltoId)) }) { Text("✓", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                                        IconButton({ vm.togliVolti(listOf(x.voltoId), p.id); tolte++; via(setOf(x.voltoId)) }) { Text("✗", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    grande?.let { x ->
        AlertDialog(onDismissRequest = { grande = null },
            text = { coil.compose.AsyncImage(x.uri, null, Modifier.fillMaxWidth().heightIn(max = 480.dp), contentScale = ContentScale.Fit) },
            confirmButton = { TextButton({ vm.confermaVolti(listOf(x.voltoId), p.id); via(setOf(x.voltoId)); grande = null }) { Text("✓ È lei/lui") } },
            dismissButton = { Row {
                TextButton({ sel = setOf(x.voltoId); grande = null; scegli = true }) { Text("È un'altra…") }
                TextButton({ vm.togliVolti(listOf(x.voltoId), p.id); tolte++; via(setOf(x.voltoId)); grande = null }) { Text("✗ Togli") }
            } })
    }
    if (scegli) DialogoScegliPersona("Di chi sono questi ${sel.size} volti?", persone, p.id, emptyMap(), { scegli = false },
        extra = { TextButton({ scegli = false; nuova = true }) { Text("Crea una nuova persona…") } }) { dest ->
        vm.spostaProposte(sel.toList(), dest.id, null, p.id); tolte += sel.size; via(sel); scegli = false
    }
    if (nuova) {
        var nome by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { nuova = false }, title = { Text("Nuova persona") },
            text = { OutlinedTextField(nome, { nome = it }, singleLine = true, label = { Text("Nome") }) },
            confirmButton = { TextButton({ vm.spostaProposte(sel.toList(), null, nome, p.id); tolte += sel.size; via(sel); nuova = false }, enabled = nome.isNotBlank() && sel.isNotEmpty()) { Text("Crea e sposta") } },
            dismissButton = { TextButton({ nuova = false }) { Text("Annulla") } })
    }
}


/**
 * Volti fuori dai gruppi (mai raggruppati, tolti a mano, soli in un gruppo): sfogliabili dal più grande,
 * oppure ordinati per somiglianza a un volto scelto («Simili a questo»); si assegnano in blocco a una persona o a una nuova.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DialogoFuoriGruppi(vm: AppVM, chiudi: () -> Unit) {
    val persone by vm.persone.collectAsStateWithLifecycle()
    var tipi by remember { mutableStateOf(setOf(0, 1)) }
    var rif by remember { mutableStateOf<Db.Proposta?>(null) }
    var quanti by remember { mutableIntStateOf(120) }
    var giro by remember { mutableIntStateOf(0) }
    var lista by remember { mutableStateOf<List<Db.Proposta>?>(null) }
    var sel by remember { mutableStateOf(setOf<Long>()) }
    var scegli by remember { mutableStateOf(false) }
    var nuova by remember { mutableStateOf(false) }
    var grande by remember { mutableStateOf<Db.Proposta?>(null) }
    var fatti by remember { mutableIntStateOf(0) }
    var setaccio by remember { mutableStateOf(Setaccio()) }
    var filtri by remember { mutableStateOf(false) }
    var nonVolti by remember { mutableStateOf(false) }
    LaunchedEffect(tipi, rif, quanti, giro, setaccio) { lista = null; sel = emptySet(); lista = vm.fuoriGruppi(tipi, rif?.voltoId, quanti, setaccio) }
    fun via(ids: Set<Long>) { lista = lista?.filter { it.voltoId !in ids }; sel = sel - ids }
    androidx.compose.ui.window.Dialog(chiudi, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = LocalMargineBasso.current)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(chiudi) { Icon(Icons.Default.Close, "Chiudi") }
                    Text("Setaccio volti senza nome", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                }
                if (sel.isEmpty()) {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item { FilterChip(0 in tipi, { tipi = if (0 in tipi) tipi - 0 else tipi + 0 }, label = { Text("Mai raggruppati") }) }
                        item { FilterChip(1 in tipi, { tipi = if (1 in tipi) tipi - 1 else tipi + 1 }, label = { Text("Tolti dai gruppi") }) }
                        item { FilterChip(2 in tipi, { tipi = if (2 in tipi) tipi - 2 else tipi + 2 }, label = { Text("Gruppi senza nome") }) }
                        item { FilterChip(3 in tipi, { tipi = if (3 in tipi) tipi - 3 else tipi + 3 }, label = { Text("Non volti") }) }
                    }
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button({ filtri = true }) { Text(if (setaccio.attivi == 0) "Filtri…" else "Filtri (${setaccio.attivi})") }
                        if (setaccio.attivi > 0) TextButton({ setaccio = Setaccio() }) { Text("Togli filtri") }
                    }
                    if (setaccio.attivi > 0) Text(descriviSetaccio(setaccio), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp, 0.dp))
                    if (rif != null) Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        VoltoMini(rif!!.voltoId, rif!!.uri, rif!!.l, rif!!.t, rif!!.r, rif!!.b, 40.dp)
                        Text("  Ordinati per somiglianza a questo volto", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton({ rif = null }) { Text("Togli") }
                    } else Text("Dal volto più grande. Tocca un volto: «Simili a questo» li ordina per somiglianza, così trovi insieme le foto della stessa persona; da lì anche «Non è un volto…». " +
                        "Tieni premuto per selezionarne più di uno e assegnarli o segnarli come non volti.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp, 0.dp))
                } else Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ sel = emptySet() }) { Icon(Icons.Default.Close, "Annulla selezione") }
                    Text("${sel.size}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    val soloNonVolti = lista?.filter { it.voltoId in sel }?.all { it.gruppo == Db.NON_VOLTO } == true
                    if (soloNonVolti) Button({ vm.ripristinaVolti(sel.toList()); via(sel) }) { Text("È un volto") }
                    else {
                        TextButton({ nonVolti = true }) { Text("Non volti…") }
                        TextButton({ nuova = true }) { Text("Nuova…") }
                        Button({ scegli = true }) { Text("Assegna a…") }
                    }
                }
                val l = lista
                when {
                    l == null -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp)); Text("  Cerco…") }
                    l.isEmpty() -> Text((if (fatti > 0) "Fatto: $fatti volti assegnati. " else "") + "Nessun volto in questa categoria.", Modifier.padding(16.dp))
                    else -> {
                        if (sel.isEmpty()) Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${l.size} di ${vm.totaleProposte}" + if (fatti > 0) " · $fatti assegnati" else "", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge)
                            if (l.size >= quanti) TextButton({ quanti += 120 }) { Text("Altri 120") }
                        }
                        LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp)) {
                            items(l, key = { it.voltoId }) { x ->
                                val scelto = x.voltoId in sel
                                Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(Modifier.combinedClickable(
                                        onClick = { if (sel.isNotEmpty()) sel = if (scelto) sel - x.voltoId else sel + x.voltoId else grande = x },
                                        onLongClick = { sel = if (scelto) sel - x.voltoId else sel + x.voltoId })) {
                                        VoltoMini(x.voltoId, x.uri, x.l, x.t, x.r, x.b, 80.dp)
                                        if (scelto) Box(Modifier.size(80.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.CheckCircle, null, tint = Color.White)
                                        }
                                    }
                                    Text((if (rif != null) "${(x.sim * 100).toInt()}% · " else "") + if (x.scartato) "tolto" else if (x.gruppo == Db.NON_VOLTO) "non volto" else if (x.gruppo == 0L) "libero" else "in gruppo",
                                        style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    grande?.let { x ->
        AlertDialog(onDismissRequest = { grande = null },
            text = { Column {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                    VoltoMini(x.voltoId, x.uri, x.l, x.t, x.r, x.b, 48.dp)
                    Text("  Il riquadro scelto in questa foto", style = MaterialTheme.typography.bodySmall)
                }
                coil.compose.AsyncImage(x.uri, null, Modifier.fillMaxWidth().heightIn(max = 420.dp), contentScale = ContentScale.Fit)
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(Modifier.padding(top = 8.dp)) {
                    TextButton({ rif = x; grande = null }) { Text("Simili a questo") }
                    if (x.gruppo == Db.NON_VOLTO) TextButton({ vm.ripristinaVolti(listOf(x.voltoId)); via(setOf(x.voltoId)); grande = null }) { Text("È un volto") }
                    else {
                        TextButton({ sel = setOf(x.voltoId); grande = null; scegli = true }) { Text("Assegna a…") }
                        TextButton({ sel = setOf(x.voltoId); grande = null; nonVolti = true }) { Text("Non è un volto…", color = MaterialTheme.colorScheme.error) }
                    }
                }
            } },
            confirmButton = {},
            dismissButton = { TextButton({ grande = null }) { Text("Chiudi") } })
    }
    if (filtri) DialogoFiltriSetaccio(vm, tipi, setaccio, { filtri = false }) { setaccio = it; quanti = 120 }
    if (nonVolti) DialogoNonVolto(vm, sel.size, { nonVolti = false }) { cosa -> vm.nonVolti(sel.toList(), cosa); via(sel); nonVolti = false }
    if (scegli) DialogoScegliPersona("Di chi sono questi ${sel.size} volti?", persone, null, emptyMap(), { scegli = false },
        extra = { TextButton({ scegli = false; nuova = true }) { Text("Crea una nuova persona…") } }) { dest ->
        vm.confermaProposte(sel.toList(), dest.id); fatti += sel.size; via(sel); scegli = false
    }
    if (nuova) {
        var nome by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { nuova = false }, title = { Text("Nuova persona") },
            text = { OutlinedTextField(nome, { nome = it }, singleLine = true, label = { Text("Nome") }) },
            confirmButton = { TextButton({ vm.spostaProposte(sel.toList(), null, nome, -1L); fatti += sel.size; via(sel); nuova = false }, enabled = nome.isNotBlank() && sel.isNotEmpty()) { Text("Crea e assegna") } },
            dismissButton = { TextButton({ nuova = false }) { Text("Annulla") } })
    }
}


/** Sceglie i gruppi (Famiglia, Ufficio, un social…) di una persona; se ne possono creare di nuovi */
@Composable
fun DialogoCerchiePersona(vm: AppVM, p: Persona, chiudi: () -> Unit) {
    val persone by vm.persone.collectAsStateWithLifecycle()
    val esistenti = remember(persone) { (persone.flatMap { it.cerchie } + listOf("Famiglia", "Amici", "Lavoro")).distinct().sortedBy { it.lowercase() } }
    var scelte by remember { mutableStateOf(p.cerchie.toSet()) }
    var nuova by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = chiudi, title = { Text("Gruppi di ${p.nome ?: "questa persona"}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Una persona può stare in più gruppi.", style = MaterialTheme.typography.bodySmall)
                for (c in (esistenti + scelte).distinct().sortedBy { it.lowercase() }) Row(Modifier.fillMaxWidth().clickable { scelte = if (c in scelte) scelte - c else scelte + c }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(c in scelte, { scelte = if (it) scelte + c else scelte - c }); Text(c)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(nuova, { nuova = it }, Modifier.weight(1f), singleLine = true, label = { Text("Nuovo gruppo") }, placeholder = { Text("es. Ufficio, Facebook") })
                    TextButton({ scelte = scelte + nuova.trim(); nuova = "" }, enabled = nuova.isNotBlank()) { Text("Aggiungi") }
                }
            }
        },
        confirmButton = { TextButton({ vm.impostaCerchie(p.id, scelte + listOfNotNull(nuova.trim().takeIf { it.isNotEmpty() })); chiudi() }) { Text("Salva") } },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } })
}

/** Elenco dei gruppi: rinomina, elimina, e scelta dei membri in blocco */
@Composable
fun DialogoGestisciCerchie(vm: AppVM, persone: List<Persona>, cerchie: Map<String, Int>, chiudi: () -> Unit) {
    var membri by remember { mutableStateOf<String?>(null) }
    var rinomina by remember { mutableStateOf<String?>(null) }
    var elimina by remember { mutableStateOf<String?>(null) }
    var nuova by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = chiudi, title = { Text("Gruppi di persone") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (cerchie.isEmpty()) Text("Nessun gruppo ancora. Creane uno qui sotto e scegli chi ne fa parte, oppure apri una persona e tocca «Gruppi…».", style = MaterialTheme.typography.bodySmall)
                for ((c, n) in cerchie) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$c ($n)", Modifier.weight(1f).clickable { membri = c }.padding(vertical = 8.dp))
                    IconButton({ rinomina = c }) { Icon(Icons.Default.Edit, "Rinomina") }
                    IconButton({ elimina = c }) { Icon(Icons.Default.Delete, "Elimina") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(nuova, { nuova = it }, Modifier.weight(1f), singleLine = true, label = { Text("Nuovo gruppo") })
                    TextButton({ membri = nuova.trim().replace("|", "/"); nuova = "" }, enabled = nuova.isNotBlank()) { Text("Scegli chi…") }
                }
                Text("Tocca un gruppo per scegliere chi ne fa parte.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(chiudi) { Text("Chiudi") } })
    membri?.let { c -> DialogoMembriCerchia(vm, c, persone) { membri = null } }
    rinomina?.let { c ->
        var n by remember(c) { mutableStateOf(c) }
        AlertDialog(onDismissRequest = { rinomina = null }, title = { Text("Rinomina gruppo") },
            text = { OutlinedTextField(n, { n = it }, singleLine = true) },
            confirmButton = { TextButton({ vm.rinominaCerchia(c, n.trim()); if (vm.cerchiaPersone == c) vm.cerchiaPersone = n.trim(); rinomina = null }, enabled = n.isNotBlank()) { Text("Rinomina") } },
            dismissButton = { TextButton({ rinomina = null }) { Text("Annulla") } })
    }
    elimina?.let { c ->
        AlertDialog(onDismissRequest = { elimina = null }, title = { Text("Eliminare il gruppo «$c»?") },
            text = { Text("Le persone restano: viene tolta solo l'etichetta del gruppo.") },
            confirmButton = { TextButton({ vm.rinominaCerchia(c, null); if (vm.cerchiaPersone == c) vm.cerchiaPersone = null; elimina = null }) { Text("Elimina") } },
            dismissButton = { TextButton({ elimina = null }) { Text("Annulla") } })
    }
}

@Composable
fun DialogoMembriCerchia(vm: AppVM, cerchia: String, persone: List<Persona>, chiudi: () -> Unit) {
    val candidati = remember(persone) { persone.filter { it.nome != null }.sortedBy { it.nome!!.lowercase() } }
    var dentro by remember(cerchia) { mutableStateOf(candidati.filter { cerchia in it.cerchie }.map { it.id }.toSet()) }
    var cerca by remember { mutableStateOf("") }
    val q = Testo.normalizza(cerca)
    AlertDialog(onDismissRequest = chiudi, title = { Text("Chi è in «$cerchia»? (${dentro.size})") },
        text = {
            Column {
                OutlinedTextField(cerca, { cerca = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Cerca un nome") }, leadingIcon = { Icon(Icons.Default.Search, null) })
                if (candidati.isEmpty()) Text("Servono persone con un nome.", Modifier.padding(8.dp))
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(candidati.filter { q.isEmpty() || Testo.normalizza(it.nome!!).contains(q) }, key = { it.id }) { p ->
                        Row(Modifier.fillMaxWidth().clickable { dentro = if (p.id in dentro) dentro - p.id else dentro + p.id }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(p.id in dentro, { dentro = if (it) dentro + p.id else dentro - p.id })
                            VoltoMini(p, 36.dp)
                            Text("  ${p.nome}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ vm.membriCerchia(cerchia, dentro); chiudi() }) { Text("Salva") } },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } })
}


/** Gestore della memoria: quanta ne usa l'app, come carica l'elenco delle foto, pulsante per liberarla */
@Composable
private fun CardMemoria(vm: AppVM) {
    val ctx = LocalContext.current
    val foto by vm.foto.collectAsStateWithLifecycle()
    val conteggi by vm.conteggi.collectAsStateWithLifecycle()
    val leggero by vm.elencoLeggero.collectAsStateWithLifecycle()
    var stato by remember { mutableStateOf(GestoreMemoria.stato()) }
    var modo by remember { mutableStateOf(GestoreMemoria.modo(ctx)) }
    var problema by remember { mutableLongStateOf(GestoreMemoria.ultimoProblema(ctx)) }
    LaunchedEffect(Unit) { while (true) { stato = GestoreMemoria.stato(); kotlinx.coroutines.delay(2000) } }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Memoria", fontWeight = FontWeight.Bold)
            Text("In uso ${stato.usataMb} MB di ${stato.massimaMb} MB concessi da Android", style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(progress = { stato.quota.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                color = if (stato.quota > 0.85f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            val n = conteggi.first
            Text(
                (if (foto.isEmpty()) "Elenco delle foto non in memoria (si carica quando serve)." else "Elenco in memoria: ${foto.size} voci, " +
                    (if (leggero) "leggero" else "completo") + " (circa ${GestoreMemoria.stimaMb(foto.size, leggero)} MB).") +
                    " Completo servirebbe circa ${GestoreMemoria.stimaMb(n, false)} MB, leggero circa ${GestoreMemoria.stimaMb(n, true)} MB.",
                style = MaterialTheme.typography.bodySmall)
            Text("Caricamento dell'elenco", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((k, t) in listOf(GestoreMemoria.AUTO to "Automatico", GestoreMemoria.LEGGERO to "Leggero", GestoreMemoria.COMPLETO to "Completo"))
                    FilterChip(modo == k, { modo = k; vm.cambiaModoMemoria(k) }, label = { Text(t) })
            }
            Text(when (modo) {
                GestoreMemoria.LEGGERO -> "Del testo letto nelle foto resta in memoria solo l'inizio: la ricerca di una scritta guarda nel database (un po' più lenta). Tutto il resto è uguale."
                GestoreMemoria.COMPLETO -> "Tutto in memoria: ricerca più veloce, ma con molte foto l'app può chiudersi per memoria esaurita."
                else -> "Sceglie da solo: completo se c'è memoria in abbondanza, altrimenti leggero. Dopo un esaurimento di memoria resta leggero per 30 giorni."
            }, style = MaterialTheme.typography.bodySmall)
            if (problema > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Ultimo esaurimento di memoria: " + java.text.SimpleDateFormat("d/M/yyyy HH:mm", java.util.Locale.ITALY).format(java.util.Date(problema)),
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                TextButton({ GestoreMemoria.azzeraProblemi(ctx); problema = 0 }) { Text("Dimentica") }
            }
            OutlinedButton({ vm.liberaMemoria(); stato = GestoreMemoria.stato() }, Modifier.padding(top = 4.dp)) { Text("Libera memoria ora") }
            Text("Svuota le immagini tenute in memoria (si ricaricano quando servono). Quando l'app va in secondo piano o Android chiede memoria lo fa da sola.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}


/** Copia → FotoIdx minimo, per usare copia/sposta/elimina anche sui file doppi */
private fun Db.Copia.comeFoto() = FotoIdx(id, data, nome, album, emptyMap(), volti, 0f, "", persone = emptySet(), uri = uri, cartella = cartella)

/** Dove si trova questa foto: tutti i file identici sui vari dischi, con sposta/elimina sul singolo file */
@Composable
fun DialogoDove(vm: AppVM, f: FotoIdx, chiudi: () -> Unit) {
    var giro by remember { mutableIntStateOf(0) }
    val l by produceState<List<Db.Copia>?>(null, f.id, giro) { value = vm.identiche(listOf(f.id))[f.id] ?: emptyList() }
    var azione by remember { mutableStateOf<Pair<TipoOp, Db.Copia>?>(null) }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    AlertDialog(onDismissRequest = chiudi, title = { Text(if ((l?.size ?: 0) > 1) "${l!!.size} file identici" else "Dove si trova") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            val v = l
            if (v == null) CircularProgressIndicator() else {
                if (v.size <= 1) Text("Non ci sono copie identiche note di questa foto.", style = MaterialTheme.typography.bodySmall)
                for (c in v) Column(Modifier.padding(vertical = 4.dp)) {
                    Text((if (c.principale) "★ " else "") + vm.percorsoDi(c), style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (c.principale) FontWeight.Bold else FontWeight.Normal)
                    Text(if (c.principale) "conta nell'app" else if (c.unita) "copia unita a questa" else "identica, non ancora unita", style = MaterialTheme.typography.labelSmall)
                    if (!c.principale) Row {
                        TextButton({ azione = TipoOp.SPOSTA to c }) { Text("Sposta") }
                        TextButton({ azione = TipoOp.CESTINO to c }) { Text("Cestino") }
                    }
                }
                Text("Sposta e Cestino agiscono sul file vero, dopo la tua conferma.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            }
        } },
        confirmButton = { TextButton(chiudi) { Text("Chiudi") } },
        dismissButton = { TextButton({ l?.let { v -> clip.setText(androidx.compose.ui.text.AnnotatedString(v.joinToString("\n") { vm.percorsoDi(it) })) } }) { Text("Copia percorsi") } })
    azione?.let { (t, c) -> DialogoAzione(vm, t, listOf(c.comeFoto()), chiudi = { azione = null }) { azione = null; giro++ } }
}

/** Tutti i percorsi delle foto di una persona (con le copie identiche sui vari dischi): riepilogo e salvataggio in PDF o CSV */
@Composable
fun DialogoPercorsiPersona(vm: AppVM, p: Persona, chiudi: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var conCopie by remember { mutableStateOf(true) }
    val gruppi by produceState<Map<Long, List<Db.Copia>>?>(null, p.id) { value = vm.identiche(vm.fotoIdPersona(p.id)) }
    val voci = remember(gruppi, conCopie) {
        gruppi?.values?.mapIndexed { i, l -> (if (conCopie) l else l.filter { it.principale }).map { c ->
            Percorsi.Voce(i + 1, vm.discoDi(c), vm.relativoDi(c), vm.percorsoDi(c), c.data, c.principale, c.unita, l.size - 1)
        } }?.flatten()
    }
    var esito by remember { mutableStateOf<String?>(null) }
    val nome = (p.nome ?: "persona").replace(Regex("[^\\p{L}\\p{N} _-]"), "")
    fun salva(u: Uri?, pdf: Boolean) {
        val v = voci ?: return; u ?: return
        scope.launch {
            esito = withContext(Dispatchers.IO) { runCatching { if (pdf) Percorsi.pdf(ctx, u, "Foto di ${p.nome ?: "persona senza nome"}", v) else Percorsi.csv(ctx, u, v) }
                .fold({ "Salvato." }, { "Non salvato: ${it.message}" }) }
        }
    }
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { salva(it, true) }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { salva(it, false) }
    AlertDialog(onDismissRequest = chiudi, title = { Text("Dove sono le foto di ${p.nome ?: "questa persona"}") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            val g = gruppi; val v = voci
            if (g == null || v == null) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp)); Text("  Cerco i file…") }
            else {
                val doppie = g.values.count { it.size > 1 }
                Text("${g.size} foto, ${g.values.sumOf { it.size }} file in tutto. $doppie foto hanno copie identiche" +
                    (if (doppie > 0) " (${g.values.sumOf { it.size - 1 }} copie)." else "."), style = MaterialTheme.typography.bodyMedium)
                Text("Per disco:", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
                for ((d, l) in g.values.flatten().groupBy { vm.discoDi(it) }.entries.sortedByDescending { it.value.size })
                    Text("• $d: ${l.size} file", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { conCopie = !conCopie }) {
                    Checkbox(conCopie, { conCopie = it }); Text("Includi le copie identiche", style = MaterialTheme.typography.bodySmall)
                }
                Text("Il PDF raggruppa i file identici (★ = quello che conta nell'app). Il CSV si apre in Excel o si usa con un file manager/script.",
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    Button({ pdf.launch("Foto $nome.pdf") }, enabled = v.isNotEmpty()) { Text("Salva PDF") }
                    OutlinedButton({ csv.launch("Foto $nome.csv") }, enabled = v.isNotEmpty()) { Text("Salva CSV") }
                }
                esito?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold) }
                Text("Anteprima", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                for (x in v.take(150)) Text((if (x.principale) "★ " else "   ") + x.completo, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (v.size > 150) Text("… e altri ${v.size - 150} (tutti nel PDF/CSV)", style = MaterialTheme.typography.labelSmall)
            }
        } },
        confirmButton = { TextButton(chiudi) { Text("Chiudi") } })
}


/** indirizzo apribile di un profilo social scritto a mano (null se è solo un @nome senza sito) */
fun indirizzoSocial(s: String): String? {
    val t = s.trim()
    return when {
        t.startsWith("http://") || t.startsWith("https://") -> t
        ' ' !in t && '.' in t && !t.startsWith("@") -> "https://$t"
        else -> null
    }
}

/** Due campi per i profili social della persona (indirizzo o @nome); toccandoli nella scheda si aprono */
@Composable
fun DialogoSocial(nome: String?, attuali: List<String>, chiudi: () -> Unit, salva: (List<String>) -> Unit) {
    var a by remember { mutableStateOf(attuali.getOrElse(0) { "" }) }
    var b by remember { mutableStateOf(attuali.getOrElse(1) { "" }) }
    AlertDialog(onDismissRequest = chiudi, title = { Text("Profili social di ${nome ?: "questa persona"}") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(a, { a = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Profilo 1") }, placeholder = { Text("es. instagram.com/nome") })
            OutlinedTextField(b, { b = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Profilo 2") }, placeholder = { Text("es. facebook.com/nome o @nome") })
            Text("Restano solo sul telefono. Con un indirizzo (es. instagram.com/…) toccandolo nella scheda si apre il profilo; un @nome si può cercare nell'elenco persone.",
                style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { TextButton({ salva(listOf(a, b)); chiudi() }) { Text("Salva") } },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } })
}

private val CAPELLI_SETACCIO = linkedMapOf("biondo" to "biondi", "castano" to "castani", "nero" to "neri", "rosso" to "rossi", "grigio" to "grigi/bianchi")

fun descriviSetaccio(s: Setaccio): String = listOfNotNull(
    s.sesso,
    if (s.etaMin != null || s.etaMax != null) "età ${s.etaMin ?: 0}–${s.etaMax ?: "90+"}" else null,
    s.capelli.takeIf { it.isNotEmpty() }?.joinToString("/", "capelli ") { CAPELLI_SETACCIO[it] ?: it },
    s.abiti.takeIf { it.isNotEmpty() }?.joinToString("/", "abiti ") { it },
    s.capi.takeIf { it.isNotEmpty() }?.joinToString("/") { it },
    s.disco?.let { if (it.isEmpty()) "galleria del telefono" else nomeCartella(it) },
    s.album?.let { "cartella $it" },
    when (s.gps) { true -> "con posizione GPS"; false -> "senza posizione"; null -> null },
    s.luogo?.let { Luoghi.descrizione(it) ?: "luogo" },
    s.accessori.takeIf { it.isNotEmpty() }?.joinToString(", ") { ACCESSORI[it] ?: it },
    if (s.nitidi) "solo volti nitidi" else null,
    if (s.daAnno != null || s.aAnno != null) "anni ${s.daAnno ?: "…"}–${s.aAnno ?: "…"}" else null,
).joinToString(" · ")

/** Pannello dei filtri del setaccio: mostra solo i valori che esistono davvero tra i volti scelti, con quanti ce ne sono */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DialogoFiltriSetaccio(vm: AppVM, tipi: Set<Int>, iniziale: Setaccio, chiudi: () -> Unit, applica: (Setaccio) -> Unit) {
    var s by remember { mutableStateOf(iniziale) }
    val op by produceState<Db.OpzioniSetaccio?>(null, tipi, s.disco) { value = vm.opzioniSetaccio(tipi, s.disco) }
    androidx.compose.ui.window.Dialog(chiudi, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = LocalMargineBasso.current)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(chiudi) { Icon(Icons.Default.Close, "Chiudi") }
                    Text("Filtri del setaccio", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton({ s = Setaccio() }) { Text("Azzera") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    val o = op
                    if (o == null) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp)); Text("  Guardo cosa c'è…") }
                    TitoloSetaccio("Sesso")
                    FlowRow {
                        SceltaSetaccio(s.sesso == null, "Tutti") { s = s.copy(sesso = null) }
                        SceltaSetaccio(s.sesso == "donna", "Donna") { s = s.copy(sesso = "donna") }
                        SceltaSetaccio(s.sesso == "uomo", "Uomo") { s = s.copy(sesso = "uomo") }
                    }
                    TitoloSetaccio("Età: " + if (s.etaMin == null && s.etaMax == null) "qualsiasi" else "${s.etaMin ?: 0}–${s.etaMax ?: 90}" + if (s.etaMax == null) "+" else "")
                    RangeSlider((s.etaMin ?: 0).toFloat()..(s.etaMax ?: 90).toFloat(), { r ->
                        val a = r.start.toInt(); val b = r.endInclusive.toInt()
                        s = s.copy(etaMin = a.takeIf { it > 0 }, etaMax = b.takeIf { it < 90 })
                    }, valueRange = 0f..90f, steps = 17)
                    Text("Età e sesso valgono solo sui volti abbastanza grandi o corretti a mano: le stime sono approssimative.", style = MaterialTheme.typography.bodySmall)
                    TitoloSetaccio("Capelli")
                    FlowRow {
                        for ((k, n) in (o?.capelli ?: CAPELLI_SETACCIO.keys.map { it to 0 })) SceltaSetaccio(k in s.capelli, (CAPELLI_SETACCIO[k] ?: k) + if (n > 0) " ($n)" else "") {
                            s = s.copy(capelli = if (k in s.capelli) s.capelli - k else s.capelli + k)
                        }
                    }
                    TitoloSetaccio("Colore degli abiti")
                    FlowRow {
                        for ((k, n) in (o?.abiti ?: Colori.NOMI.map { it to 0 })) SceltaSetaccio(k in s.abiti, k + if (n > 0) " ($n)" else "") {
                            s = s.copy(abiti = if (k in s.abiti) s.abiti - k else s.abiti + k)
                        }
                    }
                    if (!o?.capi.isNullOrEmpty()) {
                        TitoloSetaccio("Capo")
                        FlowRow { for ((k, n) in o!!.capi) SceltaSetaccio(k in s.capi, "$k ($n)") { s = s.copy(capi = if (k in s.capi) s.capi - k else s.capi + k) } }
                    }
                    TitoloSetaccio("Accessori nella foto")
                    if (o != null && o.accessori.isEmpty()) Text("Nessun accessorio riconosciuto tra questi volti.", style = MaterialTheme.typography.bodySmall)
                    FlowRow {
                        for ((k, n) in (o?.accessori ?: emptyList())) SceltaSetaccio(k in s.accessori, (ACCESSORI[k] ?: k) + " ($n)") {
                            s = s.copy(accessori = if (k in s.accessori) s.accessori - k else s.accessori + k)
                        }
                    }
                    Text("Sono riconosciuti sulla foto intera: con più persone l'accessorio può essere di un'altra.", style = MaterialTheme.typography.bodySmall)
                    TitoloSetaccio("Disco o memoria di provenienza")
                    FlowRow {
                        SceltaSetaccio(s.disco == null, "Tutti") { s = s.copy(disco = null, album = null) }
                        val nomi = nomiUnivoci((o?.dischi ?: emptyList()).map { it.first })
                        for ((k, n) in (o?.dischi ?: emptyList())) SceltaSetaccio(s.disco == k, (nomi[k] ?: k) + " ($n)") { s = s.copy(disco = k, album = null) }
                    }
                    TitoloSetaccio("Cartella")
                    var tutteCartelle by remember { mutableStateOf(false) }
                    val cartelle = o?.album ?: emptyList()
                    FlowRow {
                        SceltaSetaccio(s.album == null, "Tutte") { s = s.copy(album = null) }
                        for ((k, n) in if (tutteCartelle) cartelle else cartelle.take(15)) SceltaSetaccio(s.album == k, "$k ($n)") { s = s.copy(album = k) }
                    }
                    if (cartelle.size > 15) TextButton({ tutteCartelle = !tutteCartelle }) { Text(if (tutteCartelle) "Meno cartelle" else "Tutte le ${cartelle.size} cartelle") }
                    TitoloSetaccio("Posizione GPS")
                    FlowRow {
                        SceltaSetaccio(s.gps == null && s.luogo == null, "Indifferente") { s = s.copy(gps = null, luogo = null) }
                        SceltaSetaccio(s.gps == true && s.luogo == null, "Con posizione") { s = s.copy(gps = true, luogo = null) }
                        SceltaSetaccio(s.gps == false, "Senza posizione") { s = s.copy(gps = false, luogo = null) }
                    }
                    val luoghi = o?.luoghi ?: emptyList()
                    if (luoghi.isNotEmpty()) {
                        Text("Località:", style = MaterialTheme.typography.bodySmall)
                        FlowRow {
                            for ((k, n) in luoghi.take(30)) SceltaSetaccio(s.luogo == k, (Luoghi.descrizione(k) ?: "luogo $k") + " ($n)") { s = s.copy(luogo = if (s.luogo == k) null else k, gps = null) }
                        }
                    }
                    val anni = o?.anni
                    if (anni != null && anni.first < anni.last) {
                        TitoloSetaccio("Anno dello scatto: " + if (s.daAnno == null && s.aAnno == null) "qualsiasi" else "${s.daAnno ?: anni.first}–${s.aAnno ?: anni.last}")
                        RangeSlider((s.daAnno ?: anni.first).toFloat()..(s.aAnno ?: anni.last).toFloat(), { r ->
                            val x = r.start.toInt(); val y = r.endInclusive.toInt()
                            s = s.copy(daAnno = x.takeIf { it > anni.first }, aAnno = y.takeIf { it < anni.last })
                        }, valueRange = anni.first.toFloat()..anni.last.toFloat(), steps = (anni.last - anni.first - 1).coerceAtLeast(0))
                    }
                    TitoloSetaccio("Qualità")
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { s = s.copy(nitidi = !s.nitidi) }) {
                        Checkbox(s.nitidi, { s = s.copy(nitidi = it) }); Text("Solo volti grandi e nitidi")
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(chiudi) { Text("Annulla") }
                    Button({ applica(s); chiudi() }) { Text("Setaccia") }
                }
            }
        }
    }
}

@Composable private fun TitoloSetaccio(t: String) = Text(t, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
@Composable private fun SceltaSetaccio(on: Boolean, t: String, click: () -> Unit) = FilterChip(on, click, label = { Text(t) }, modifier = Modifier.padding(end = 6.dp))


/** margine in basso per la barra di navigazione (fornito da MainActivity) */
val LocalMargineBasso = androidx.compose.runtime.staticCompositionLocalOf { 0.dp }

/** Nomi dei dischi distinguibili: se due hanno lo stesso nome (es. quattro «Lexar») si aggiunge il loro codice */
fun nomiUnivoci(alberi: List<String>): Map<String, String> {
    val base = alberi.associateWith { if (it.isEmpty()) "Galleria del telefono" else nomeCartella(it) }
    val doppi = base.values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    return base.mapValues { (k, v) ->
        if (v !in doppi || k.isEmpty()) v
        else v + " · " + runCatching { android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(k)).substringBefore(':') }.getOrDefault("?")
    }
}


private val COSE_NON_VOLTO = listOf("cane", "gatto", "cavallo", "asino", "uccello", "pesce", "animale", "statua", "quadro", "disegno", "fumetto",
    "bambola", "pupazzo", "peluche", "maschera", "manifesto", "oggetto", "altro")

/** Segna uno o più riquadri come «non è un volto», scegliendo (se vuoi) che cos'è */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DialogoNonVolto(vm: AppVM, quanti: Int, chiudi: () -> Unit, conferma: (String?) -> Unit) {
    val usate by produceState(emptyList<Pair<String, Int>>()) { value = vm.coseNonVolto() }
    var cosa by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = chiudi, title = { Text(if (quanti == 1) "Non è un volto" else "$quanti non sono volti") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Non sarà più contato come volto né proposto nei gruppi. Se scegli che cos'è, la parola si aggiunge alle etichette della foto e la trovi cercandola.",
                style = MaterialTheme.typography.bodySmall)
            FlowRow(Modifier.padding(top = 6.dp)) {
                for (c in (usate.map { it.first } + COSE_NON_VOLTO).distinctBy { it.lowercase() })
                    FilterChip(cosa.equals(c, true), { cosa = if (cosa.equals(c, true)) "" else c }, label = { Text(c) }, modifier = Modifier.padding(end = 6.dp))
            }
            OutlinedTextField(cosa, { cosa = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Che cos'è (facoltativo)") })
            Text("Si può annullare dal Setaccio, categoria «Non volti» → «È un volto».", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        } },
        confirmButton = { TextButton({ conferma(cosa.trim().takeIf { it.isNotEmpty() && it != "altro" }) }) { Text("Conferma") } },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } })
}
