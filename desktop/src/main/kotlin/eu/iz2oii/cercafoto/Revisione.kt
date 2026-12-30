package eu.iz2oii.cercafoto

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Revisione dei volti di una persona.
 * [verifica] = false: «Trova altre foto» — volti liberi o in gruppi senza nome che le somigliano (✓ aggiunge, ✗ scarta).
 * [verifica] = true: «Verifica le foto» — suoi volti che somigliano poco al gruppo (✓ conferma, ✗ toglie).
 * In entrambi: selezione multipla (Ctrl/clic lungo) per spostare in un'altra persona o in una nuova.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DialogoRevisione(p: Persona, verifica: Boolean, chiudi: () -> Unit) {
    val persone by Stato.persone.collectAsState()
    var lista by remember { mutableStateOf<List<Db.Proposta>?>(null) }
    var giro by remember { mutableIntStateOf(0) }
    var fatte by remember { mutableIntStateOf(0) }
    var sel by remember { mutableStateOf(setOf<Long>()) }
    var scegli by remember { mutableStateOf(false) }
    var nuova by remember { mutableStateOf(false) }
    var livello by remember { mutableFloatStateOf(0f) }    // si parte stretti: sei tu ad allargare
    var quanti by remember { mutableIntStateOf(80) }
    var anche by remember { mutableStateOf(false) }
    var grande by remember { mutableStateOf<Db.Proposta?>(null) }
    LaunchedEffect(giro, quanti, anche) {
        lista = null; sel = emptySet()
        lista = if (verifica) Stato.dubbi(p.id, livello, quanti, anche) else Stato.proposte(p.id, livello, quanti, anche)
    }
    fun via(ids: Set<Long>) { lista = lista?.filter { it.voltoId !in ids }; sel = sel - ids }
    fun si(ids: List<Long>) { if (verifica) Stato.confermaVolti(ids, p.id) else Stato.assegnaVolti(ids, p.id); if (!verifica) fatte += ids.size; via(ids.toSet()) }
    fun no(ids: List<Long>) { if (verifica) { Stato.togliVolti(ids, p.id); fatte += ids.size } else ids.forEach { Stato.rifiutaVolto(it, p.id) }; via(ids.toSet()) }
    val nome = p.nome ?: "questa persona"

    Dialog(chiudi, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(0.92f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(chiudi) { Icon(Icons.Default.Close, "Chiudi") }
                    Text(if (verifica) "Sono davvero $nome?" else "È $nome?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                }
                if (sel.isEmpty()) {
                    Text(if (verifica) "I volti del gruppo che somigliano meno agli altri, dal più diverso. ✗ lo toglie (non verrà rimesso con lei/lui), ✓ conferma (non te lo chiederà più)."
                        else "Volti non ancora assegnati o in gruppi senza nome, dal più somigliante. ✓ lo aggiunge, ✗ non lo proporrà più.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Clic lungo per selezionarne più di uno e spostarli in un'altra persona. Doppio clic per la foto intera.", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text((if (verifica) "Quali mostrare: " + when { livello < 0.25f -> "solo i molto diversi"; livello < 0.6f -> "anche i dubbi"; else -> "anche gli abbastanza simili" }
                            else "Ampiezza: " + when { livello < 0.25f -> "solo molto simili"; livello < 0.55f -> "normale"; livello < 0.8f -> "larga"; else -> "molto larga" }),
                            Modifier.width(260.dp), style = MaterialTheme.typography.labelMedium)
                        Slider(livello, { livello = it }, Modifier.width(320.dp), onValueChangeFinished = { giro++ }, steps = 9)
                        Spacer(Modifier.width(16.dp))
                        Checkbox(anche, { anche = it })
                        Text(if (verifica) "Anche quelli già confermati" else "Anche i volti scartati o tolti dai gruppi", style = MaterialTheme.typography.bodySmall)
                    }
                } else Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ sel = emptySet() }) { Icon(Icons.Default.Close, "Annulla selezione") }
                    Text("${sel.size} selezionati", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    TextButton({ si(sel.toList()) }) { Text(if (verifica) "✓ Conferma" else "✓ Aggiungi") }
                    TextButton({ no(sel.toList()) }) { Text(if (verifica) "✗ Togli" else "✗ Scarta", color = MaterialTheme.colorScheme.error) }
                    TextButton({ nuova = true }) { Text("Nuova persona…") }
                    Button({ scegli = true }) { Text("Sposta in…") }
                }
                val l = lista
                when {
                    l == null -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp)); Text("  Confronto i volti…") }
                    l.isEmpty() -> Text((if (fatte > 0) "Fatto: $fatte volti. " else "") + (if (verifica) "Nessun volto dubbio a questo livello." else "Nessun volto abbastanza simile.") +
                        if (livello < 0.95f) " Sposta il cursore a destra per allargare." else "", Modifier.padding(16.dp))
                    else -> {
                        if (sel.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${l.size} di ${Db.totaleProposte} " + (if (verifica) "dubbi" else "trovate") + if (fatte > 0) " · $fatte fatti" else "",
                                Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            if (!verifica) TextButton({ si(l.map { it.voltoId }) }) { Text("Tutte ✓") }
                            TextButton({ giro++ }) { Text("Aggiorna") }
                            if (l.size >= quanti) TextButton({ quanti += 80 }) { Text("Altri 80") }
                        }
                        Box(Modifier.fillMaxSize()) {
                            val stato = rememberLazyGridState()
                            LazyVerticalGrid(GridCells.Adaptive(112.dp), Modifier.fillMaxSize().padding(end = 12.dp), state = stato) {
                                items(l, key = { it.voltoId }) { x ->
                                    val scelto = x.voltoId in sel
                                    Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box(Modifier.combinedClickable(
                                            onClick = { if (sel.isNotEmpty()) sel = if (scelto) sel - x.voltoId else sel + x.voltoId },
                                            onDoubleClick = { grande = x },
                                            onLongClick = { sel = if (scelto) sel - x.voltoId else sel + x.voltoId })) {
                                            VoltoMini(x.voltoId, 88.dp)
                                            if (scelto) Box(Modifier.size(88.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                                                Icon(Icons.Default.CheckCircle, null, tint = Color.White)
                                            }
                                        }
                                        Text("${(x.sim * 100).toInt()}%" + (if (x.scartato) " · scartato" else if (!verifica && x.gruppo == 0L) " · libero" else ""),
                                            style = MaterialTheme.typography.bodySmall, color = if (x.scartato) MaterialTheme.colorScheme.error else Color.Unspecified)
                                        if (sel.isEmpty()) Row {
                                            TextButton({ si(listOf(x.voltoId)) }) { Text("✓", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                                            TextButton({ no(listOf(x.voltoId)) }) { Text("✗", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error) }
                                        }
                                    }
                                }
                            }
                            VerticalScrollbar(rememberScrollbarAdapter(stato), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                        }
                    }
                }
            }
        }
    }
    grande?.let { x ->
        var img by remember(x.voltoId) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(x.voltoId) { img = withContext(Dispatchers.IO) { runCatching { Immagini.leggi(File(x.percorso), 1400)!!.toComposeImageBitmap() }.getOrNull() } }
        AlertDialog(onDismissRequest = { grande = null },
            text = { Box(Modifier.widthIn(max = 900.dp).heightIn(min = 200.dp, max = 640.dp), contentAlignment = Alignment.Center) {
                img?.let { Image(it, null, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit) } ?: Text(if (File(x.percorso).exists()) "Carico…" else "Foto non raggiungibile (disco scollegato?)")
            } },
            confirmButton = { TextButton({ si(listOf(x.voltoId)); grande = null }) { Text("✓ È lei/lui") } },
            dismissButton = { Row {
                TextButton({ sel = setOf(x.voltoId); grande = null; scegli = true }) { Text("È un'altra…") }
                TextButton({ no(listOf(x.voltoId)); grande = null }) { Text(if (verifica) "✗ Togli" else "✗ No") }
            } })
    }
    if (scegli) DialogoScegliPersona("Di chi sono questi ${sel.size} volti?", persone, p.id, emptyMap(), { scegli = false },
        extra = { TextButton({ scegli = false; nuova = true }) { Text("Crea una nuova persona…") } }) { dest ->
        Stato.spostaVolti(sel.toList(), dest.id, null, p.id); fatte += sel.size; via(sel); scegli = false
    }
    if (nuova) {
        var n by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { nuova = false }, title = { Text("Nuova persona") },
            text = { OutlinedTextField(n, { n = it }, singleLine = true, label = { Text("Nome") }) },
            confirmButton = { TextButton({ Stato.spostaVolti(sel.toList(), null, n, p.id); fatte += sel.size; via(sel); nuova = false }, enabled = n.isNotBlank() && sel.isNotEmpty()) { Text("Crea e sposta") } },
            dismissButton = { TextButton({ nuova = false }) { Text("Annulla") } })
    }
}


/** Volti fuori dai gruppi (mai raggruppati, tolti, soli): dal più grande o per somiglianza a un volto scelto; si assegnano in blocco */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DialogoFuoriGruppi(chiudi: () -> Unit) {
    val persone by Stato.persone.collectAsState()
    var tipi by remember { mutableStateOf(setOf(0, 1)) }
    var rif by remember { mutableStateOf<Db.Proposta?>(null) }
    var quanti by remember { mutableIntStateOf(150) }
    var lista by remember { mutableStateOf<List<Db.Proposta>?>(null) }
    var sel by remember { mutableStateOf(setOf<Long>()) }
    var scegli by remember { mutableStateOf(false) }
    var nuova by remember { mutableStateOf(false) }
    var grande by remember { mutableStateOf<Db.Proposta?>(null) }
    var fatti by remember { mutableIntStateOf(0) }
    var setaccio by remember { mutableStateOf(Setaccio()) }
    var filtri by remember { mutableStateOf(false) }
    LaunchedEffect(tipi, rif, quanti, setaccio) { lista = null; sel = emptySet(); lista = Stato.fuoriGruppi(tipi, rif?.voltoId, quanti, setaccio) }
    fun via(ids: Set<Long>) { lista = lista?.filter { it.voltoId !in ids }; sel = sel - ids }
    Dialog(chiudi, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(0.92f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(chiudi) { Icon(Icons.Default.Close, "Chiudi") }
                    Text("Setaccio volti senza nome", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                }
                if (sel.isEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(0 in tipi, { tipi = if (0 in tipi) tipi - 0 else tipi + 0 }, label = { Text("Mai raggruppati") })
                        FilterChip(1 in tipi, { tipi = if (1 in tipi) tipi - 1 else tipi + 1 }, label = { Text("Tolti dai gruppi") })
                        FilterChip(2 in tipi, { tipi = if (2 in tipi) tipi - 2 else tipi + 2 }, label = { Text("Gruppi senza nome") })
                        Spacer(Modifier.width(12.dp))
                        Button({ filtri = true }) { Text(if (setaccio.attivi == 0) "Filtri…" else "Filtri (${setaccio.attivi})") }
                        if (setaccio.attivi > 0) TextButton({ setaccio = Setaccio() }) { Text("Togli filtri") }
                        Spacer(Modifier.width(12.dp))
                        rif?.let { r ->
                            VoltoMini(r.voltoId, 36.dp)
                            Text("  ordinati per somiglianza a questo volto", style = MaterialTheme.typography.bodySmall)
                            TextButton({ rif = null }) { Text("Togli") }
                        }
                    }
                    if (setaccio.attivi > 0) Text(descriviSetaccio(setaccio), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    if (rif == null) Text("Dal volto più grande. Doppio clic su un volto per la foto intera e «Simili a questo», che li ordina per somiglianza. " +
                        "Clic lungo per selezionarne più di uno e assegnarli.", style = MaterialTheme.typography.bodySmall)
                } else Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ sel = emptySet() }) { Icon(Icons.Default.Close, "Annulla selezione") }
                    Text("${sel.size} selezionati", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    TextButton({ nuova = true }) { Text("Nuova persona…") }
                    Button({ scegli = true }) { Text("Assegna a…") }
                }
                val l = lista
                when {
                    l == null -> Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp)); Text("  Cerco…") }
                    l.isEmpty() -> Text((if (fatti > 0) "Fatto: $fatti volti assegnati. " else "") + "Nessun volto in questa categoria.", Modifier.padding(16.dp))
                    else -> {
                        if (sel.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${l.size} di ${Db.totaleProposte}" + if (fatti > 0) " · $fatti assegnati" else "", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                            if (l.size >= quanti) TextButton({ quanti += 150 }) { Text("Altri 150") }
                        }
                        Box(Modifier.fillMaxSize()) {
                            val stato = rememberLazyGridState()
                            LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize().padding(end = 12.dp), state = stato) {
                                items(l, key = { it.voltoId }) { x ->
                                    val scelto = x.voltoId in sel
                                    Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box(Modifier.combinedClickable(
                                            onClick = { if (sel.isNotEmpty()) sel = if (scelto) sel - x.voltoId else sel + x.voltoId },
                                            onDoubleClick = { grande = x },
                                            onLongClick = { sel = if (scelto) sel - x.voltoId else sel + x.voltoId })) {
                                            VoltoMini(x.voltoId, 84.dp)
                                            if (scelto) Box(Modifier.size(84.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                                                Icon(Icons.Default.CheckCircle, null, tint = Color.White)
                                            }
                                        }
                                        Text((if (rif != null) "${(x.sim * 100).toInt()}% · " else "") + if (x.scartato) "tolto" else if (x.gruppo == 0L) "libero" else "in gruppo",
                                            style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            VerticalScrollbar(rememberScrollbarAdapter(stato), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                        }
                    }
                }
            }
        }
    }
    grande?.let { x ->
        var img by remember(x.voltoId) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(x.voltoId) { img = withContext(Dispatchers.IO) { runCatching { Immagini.leggi(File(x.percorso), 1400)!!.toComposeImageBitmap() }.getOrNull() } }
        AlertDialog(onDismissRequest = { grande = null },
            text = { Box(Modifier.widthIn(max = 900.dp).heightIn(min = 200.dp, max = 640.dp), contentAlignment = Alignment.Center) {
                img?.let { Image(it, null, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit) } ?: Text(if (File(x.percorso).exists()) "Carico…" else "Foto non raggiungibile (disco scollegato?)")
            } },
            confirmButton = { TextButton({ rif = x; grande = null }) { Text("Simili a questo") } },
            dismissButton = { TextButton({ sel = setOf(x.voltoId); grande = null; scegli = true }) { Text("Assegna a…") } })
    }
    if (filtri) DialogoFiltriSetaccio(tipi, setaccio, { filtri = false }) { setaccio = it; quanti = 150 }
    if (scegli) DialogoScegliPersona("Di chi sono questi ${sel.size} volti?", persone, null, emptyMap(), { scegli = false },
        extra = { TextButton({ scegli = false; nuova = true }) { Text("Crea una nuova persona…") } }) { dest ->
        Stato.assegnaVolti(sel.toList(), dest.id); fatti += sel.size; via(sel); scegli = false
    }
    if (nuova) {
        var n by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { nuova = false }, title = { Text("Nuova persona") },
            text = { OutlinedTextField(n, { n = it }, singleLine = true, label = { Text("Nome") }) },
            confirmButton = { TextButton({ Stato.spostaVolti(sel.toList(), null, n, -1L); fatti += sel.size; via(sel); nuova = false }, enabled = n.isNotBlank() && sel.isNotEmpty()) { Text("Crea e assegna") } },
            dismissButton = { TextButton({ nuova = false }) { Text("Annulla") } })
    }
}
