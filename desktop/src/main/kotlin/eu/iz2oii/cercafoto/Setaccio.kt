package eu.iz2oii.cercafoto

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File

private val CAPELLI_SETACCIO = linkedMapOf("biondo" to "biondi", "castano" to "castani", "nero" to "neri", "rosso" to "rossi", "grigio" to "grigi/bianchi")

fun descriviSetaccio(s: Setaccio): String = listOfNotNull(
    s.sesso,
    if (s.etaMin != null || s.etaMax != null) "età ${s.etaMin ?: 0}–${s.etaMax ?: "90+"}" else null,
    s.capelli.takeIf { it.isNotEmpty() }?.joinToString("/", "capelli ") { CAPELLI_SETACCIO[it] ?: it },
    s.abiti.takeIf { it.isNotEmpty() }?.joinToString("/", "abiti ") { it },
    s.capi.takeIf { it.isNotEmpty() }?.joinToString("/") { it },
    s.disco?.let { File(it).name.ifEmpty { it } },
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
fun DialogoFiltriSetaccio(tipi: Set<Int>, iniziale: Setaccio, chiudi: () -> Unit, applica: (Setaccio) -> Unit) {
    var s by remember { mutableStateOf(iniziale) }
    val op by produceState<Db.OpzioniSetaccio?>(null, tipi, s.disco) { value = Stato.opzioniSetaccio(tipi, s.disco) }
    Dialog(chiudi, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(0.9f), shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxSize().padding(8.dp)) {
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
                        for ((k, n) in (o?.dischi ?: emptyList())) SceltaSetaccio(s.disco == k, File(k).name.ifEmpty { k } + " ($n)") { s = s.copy(disco = k, album = null) }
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
