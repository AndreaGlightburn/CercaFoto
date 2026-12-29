package eu.iz2oii.cercafoto

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Sceglie i gruppi (Famiglia, Ufficio, un social…) di una persona; se ne possono creare di nuovi */
@Composable
fun DialogoCerchiePersona(p: Persona, chiudi: () -> Unit) {
    val persone by Stato.persone.collectAsState()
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
        confirmButton = { TextButton({ Stato.impostaCerchie(p.id, scelte + listOfNotNull(nuova.trim().takeIf { it.isNotEmpty() })); chiudi() }) { Text("Salva") } },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } })
}

/** Elenco dei gruppi: rinomina, elimina, e scelta dei membri in blocco */
@Composable
fun DialogoGestisciCerchie(persone: List<Persona>, cerchie: Map<String, Int>, chiudi: () -> Unit) {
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
    membri?.let { c -> DialogoMembriCerchia(c, persone) { membri = null } }
    rinomina?.let { c ->
        var n by remember(c) { mutableStateOf(c) }
        AlertDialog(onDismissRequest = { rinomina = null }, title = { Text("Rinomina gruppo") },
            text = { OutlinedTextField(n, { n = it }, singleLine = true) },
            confirmButton = { TextButton({ Stato.rinominaCerchia(c, n.trim()); if (VistaPersone.cerchia == c) VistaPersone.cerchia = n.trim(); rinomina = null }, enabled = n.isNotBlank()) { Text("Rinomina") } },
            dismissButton = { TextButton({ rinomina = null }) { Text("Annulla") } })
    }
    elimina?.let { c ->
        AlertDialog(onDismissRequest = { elimina = null }, title = { Text("Eliminare il gruppo «$c»?") },
            text = { Text("Le persone restano: viene tolta solo l'etichetta del gruppo.") },
            confirmButton = { TextButton({ Stato.rinominaCerchia(c, null); if (VistaPersone.cerchia == c) VistaPersone.cerchia = null; elimina = null }) { Text("Elimina") } },
            dismissButton = { TextButton({ elimina = null }) { Text("Annulla") } })
    }
}

@Composable
fun DialogoMembriCerchia(cerchia: String, persone: List<Persona>, chiudi: () -> Unit) {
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
        confirmButton = { TextButton({ Stato.membriCerchia(cerchia, dentro); chiudi() }) { Text("Salva") } },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } })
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
            Text("Restano solo su questo PC. Con un indirizzo (es. instagram.com/…) toccandolo nella scheda si apre il profilo; un @nome si può cercare nell'elenco persone.",
                style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { TextButton({ salva(listOf(a, b)); chiudi() }) { Text("Salva") } },
        dismissButton = { TextButton(chiudi) { Text("Annulla") } })
}
