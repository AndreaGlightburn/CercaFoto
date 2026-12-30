package eu.iz2oii.cercafoto

import android.net.Uri

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Avanzamento(val attivo: Boolean, val fase: String, val fatte: Int, val totale: Int, val prima: Int = 0, val restanteMs: Long? = null)

enum class TipoOp { COPIA, SPOSTA, CESTINO, ELIMINA }

/** Richiesta di consenso di sistema da mostrare; [dopo] va chiamato se l'utente conferma */
class Consenso(val pi: android.app.PendingIntent, val dopo: () -> Unit, val annullato: () -> Unit = {})

@OptIn(FlowPreview::class)
class AppVM(app: Application) : AndroidViewModel(app) {
    // elenco Persone: posizione, ricerca, filtri e ordine restano quando si apre una persona e si torna indietro
    val grigliaPersone = androidx.compose.foundation.lazy.grid.LazyGridState()
    var cercaPersone by androidx.compose.runtime.mutableStateOf("")
    var conNomePersone by androidx.compose.runtime.mutableStateOf<Boolean?>(null)
    var tuttePersone by androidx.compose.runtime.mutableStateOf(false)
    /** filtro per gruppo: null = tutti, "" = senza gruppo */
    var cerchiaPersone by androidx.compose.runtime.mutableStateOf<String?>(null)
    var divisePerCerchia by androidx.compose.runtime.mutableStateOf(false)
    var filtriPersone by androidx.compose.runtime.mutableStateOf(Filtri())
    var ordinePersone by androidx.compose.runtime.mutableStateOf(
        app.getSharedPreferences("impostazioni", android.content.Context.MODE_PRIVATE).getString("ordine_persone", "predefinito") ?: "predefinito")
    fun cambiaOrdinePersone(o: String) {
        ordinePersone = o
        getApplication<Application>().getSharedPreferences("impostazioni", android.content.Context.MODE_PRIVATE).edit().putString("ordine_persone", o).apply()
        viewModelScope.launch { grigliaPersone.scrollToItem(0) }
    }

    private val db = Db.get(app)

    val foto = MutableStateFlow<List<FotoIdx>>(emptyList())
    val persone = MutableStateFlow<List<Persona>>(emptyList())
    /** cresce a ogni modifica del database: la scheda di una persona rilegge le sue foto */
    val versione = MutableStateFlow(0)
    /** l'elenco attuale è stato caricato in modalità leggera (vedi [GestoreMemoria]) */
    val elencoLeggero = MutableStateFlow(false)
    private val cacheTesto = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, Set<Long>>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Set<Long>>?) = size > 30
    })
    val conteggi = MutableStateFlow(Triple(0, 0, 0))
    val query = MutableStateFlow("")
    val avanzamento = MutableStateFlow(Avanzamento(false, "", 0, 0))
    val ricalcolo = MutableStateFlow(false)
    val caricato = MutableStateFlow(false)

    val filtri = MutableStateFlow(Filtri())
    /** null = foto e video, "foto", "video" */
    val tipo = MutableStateFlow<String?>(null)
    /** ricerca per nome del file e cartelle invece che per contenuto */
    val perFile = MutableStateFlow(false)
    private val percorsi = java.util.concurrent.ConcurrentHashMap<Long, String>()
    /** percorso leggibile: cartella esterna + percorso relativo, oppure album della galleria; per i video quello del filmato */
    fun percorso(f: FotoIdx): String = percorsi.getOrPut(f.id) {
        val c = f.cartella
        if (c != null) nomeCartella(c) + "/" + (Portatile.relativo(c, f.uri) ?: f.nome) else f.album + "/" + f.nome
    }
    val nVideo = MutableStateFlow(0)
    val videoInAttesa = MutableStateFlow(0)

    private val PAROLE_VIDEO = setOf("video", "filmato", "filmati", "filmino", "filmini")

    val risultati: StateFlow<List<FotoIdx>> =
        combine(query.debounce(250), foto, persone, filtri, combine(tipo, perFile) { a, b -> a to b }) { q, f, p, fi, tf ->
            val (t, pf) = tf
            if (pf) return@combine comprimiVideo(fi.applica(Ricerca.cercaPercorso(q, f) { percorso(it) }).filter { t == null || (t == "video") == it.isVideo })
            var qn = " " + Testo.normalizza(q) + " "
            var tp = t
            for (w in PAROLE_VIDEO) if (qn.contains(" $w ")) { tp = "video"; qn = qn.replace(" $w ", " ") }
            comprimiVideo(fi.applica(Ricerca.cerca(if (tp != t) qn.trim() else q, f, p)).filter { tp == null || (tp == "video") == it.isVideo })
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Ogni video compare una volta sola: la prima voce rappresenta tutti i suoi fotogrammi presenti nella lista */
    fun comprimiVideo(l: List<FotoIdx>): List<FotoIdx> {
        val gruppi = LinkedHashMap<Uri, MutableList<FotoIdx>>()
        val pos = HashMap<Uri, Int>()
        val out = ArrayList<FotoIdx>(l.size)
        for (f in l) {
            val v = f.video
            if (v == null) { out += f; continue }
            val g = gruppi[v]
            if (g == null) { gruppi[v] = mutableListOf(f); pos[v] = out.size; out += f } else g += f
        }
        for ((v, g) in gruppi) out[pos[v]!!] = g[0].copy(momenti = g.sortedBy { it.tempo }.map { it.id })
        return out
    }

    /** Dagli id delle voci (anche raggruppate) a tutti gli id dei fotogrammi/foto che rappresentano */
    fun espandi(ids: Collection<Long>, lista: List<FotoIdx>): List<Long> {
        val per = lista.associateBy { it.id }
        return ids.flatMap { per[it]?.momenti?.takeIf { m -> m.isNotEmpty() } ?: listOf(it) }.distinct()
    }

    private var ultimoRicarico = 0

    private val stimatore = Stimatore()

    init {
        ricarica()
        viewModelScope.launch {
            WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(Indicizzatore.NOME).collect { lista ->
                val w = lista.firstOrNull()
                val attivo = w?.state == WorkInfo.State.RUNNING || w?.state == WorkInfo.State.ENQUEUED
                val fase = w?.progress?.getString("fase") ?: ""
                val fatte = w?.progress?.getInt("fatte", 0) ?: 0
                val tot = w?.progress?.getInt("totale", 0) ?: 0
                val prima = avanzamento.value
                avanzamento.value = Avanzamento(attivo, fase, fatte, tot, w?.progress?.getInt("prima", 0) ?: 0,
                    if (attivo) stimatore.aggiorna(fase, fatte, tot) else null)
                // aggiorna i risultati man mano e alla fine
                if (fase != prima.fase) ultimoRicarico = 0
                if ((prima.attivo && !attivo) || fatte - ultimoRicarico >= 100 || (fase != prima.fase && prima.fase.isNotEmpty())) {
                    ultimoRicarico = fatte
                    ricarica()
                }
                if (!attivo) ultimoRicarico = 0
            }
        }
        // lavoro dei video "in carica": mostra l'avanzamento solo mentre gira davvero
        viewModelScope.launch {
            var giraVa = false
            WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(Indicizzatore.NOME_VIDEO).collect { lista ->
                val w = lista.firstOrNull()
                val gira = w?.state == WorkInfo.State.RUNNING
                if (gira) {
                    val f = w!!.progress.getString("fase") ?: "video"; val n = w.progress.getInt("fatte", 0); val t = w.progress.getInt("totale", 0)
                    avanzamento.value = Avanzamento(true, f, n, t, 0, stimatore.aggiorna(f, n, t))
                }
                else if (giraVa) { avanzamento.value = Avanzamento(false, "", 0, 0); ricarica() }
                giraVa = gira
                videoInAttesa.value = Impostazioni.videoInAttesa(app)
            }
        }
    }

    private var ricaricaInCorso = false
    private var ricaricaAncora = false

    /** Un solo caricamento alla volta (più elenchi completi insieme esaurivano la memoria); le richieste intanto arrivate ne fanno uno solo dopo */
    // con l'app in secondo piano l'elenco completo delle foto (centinaia di MB con molte foto) si libera
    // per lasciare la memoria all'analisi, e non si ricarica finché non torni nell'app
    private var inPrimo = true
    private var daRicaricare = false
    /** svuota le cache d'immagini in memoria (si ricreano quando servono) */
    fun liberaCache() {
        val ctx = getApplication<Application>()
        runCatching { coil.Coil.imageLoader(ctx).memoryCache?.clear() }
        runCatching { svuotaCacheVolti() }
        cacheTesto.clear()
    }
    /** «Libera memoria ora» o richiesta di Android: cache e, se l'app non è in vista, anche l'elenco */
    fun liberaMemoria(ancheElenco: Boolean = false) {
        liberaCache()
        if (ancheElenco && foto.value.isNotEmpty()) { foto.value = emptyList(); daRicaricare = true }
        System.gc()
    }
    fun cambiaModoMemoria(m: String) { GestoreMemoria.setModo(getApplication(), m); ricarica() }

    fun inSecondoPiano() {
        inPrimo = false
        if (foto.value.size > 20_000) { foto.value = emptyList(); daRicaricare = true }
    }
    fun inPrimoPiano() {
        inPrimo = true
        if (daRicaricare) { daRicaricare = false; ricarica() }
    }

    fun ricarica() {
        if (!inPrimo) { daRicaricare = true; return }
        if (ricaricaInCorso) { ricaricaAncora = true; return }
        ricaricaInCorso = true
        viewModelScope.launch {
            try {
                do {
                    ricaricaAncora = false
                    // prima i numeri e le persone (veloci), poi l'elenco completo delle foto (lento con molte foto)
                    conteggi.value = withContext(Dispatchers.IO) { db.conteggi() }
                    persone.value = withContext(Dispatchers.IO) { db.caricaPersone() }
                    versione.value++
                    // con molte foto il vecchio elenco e il nuovo non stanno in memoria insieme: il vecchio si libera prima
                    if (foto.value.size > 20_000) { foto.value = emptyList(); System.gc() }
                    val ctx = getApplication<Application>()
                    var leggero = GestoreMemoria.leggero(ctx, conteggi.value.first)
                    val l = try { withContext(Dispatchers.IO) { db.caricaFoto(leggero = leggero) } } catch (e: OutOfMemoryError) {
                        // memoria finita: si annota (l'automatico resterà leggero) e si riprova subito in leggero
                        GestoreMemoria.segnaProblema(ctx)
                        if (leggero) throw e
                        Registro.scrivi(ctx, "Memoria insufficiente per l'elenco completo: passo al caricamento leggero", e)
                        leggero = true; liberaCache(); System.gc()
                        withContext(Dispatchers.IO) { db.caricaFoto(leggero = true) }
                    }
                    cacheTesto.clear()
                    Ricerca.testoEsterno = if (leggero) { t -> cacheTesto[t] ?: runCatching { db.idConTesto(t) }.getOrDefault(emptySet()).also { cacheTesto[t] = it } } else null
                    elencoLeggero.value = leggero
                    foto.value = l; caricato.value = true
                    nVideo.value = withContext(Dispatchers.IO) { db.contaVideo() }
                    videoInAttesa.value = Impostazioni.videoInAttesa(getApplication())
                } while (ricaricaAncora)
            } catch (e: OutOfMemoryError) {
                Registro.scrivi(getApplication(), "Memoria insufficiente caricando l'elenco delle foto", e)
                // meglio nessun elenco che uno vecchio: le schede delle persone leggono dal database
                foto.value = emptyList()
            } finally { ricaricaInCorso = false }
        }
    }

    private fun op(blocco: () -> Unit) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { blocco() }
            ricarica()
        }
    }

    fun rinomina(id: Long, nome: String) = op { db.rinomina(id, nome) }
    /** con la data di nascita servono le date di scatto delle sue foto: lette subito, senza aspettare l'indicizzazione */
    fun impostaNascita(id: Long, nascita: String?) = op {
        db.impostaNascita(id, nascita)
        if (nascita != null) for (x in db.senzaMetaDi(id)) runCatching {
            val m = x.video?.let { Metadati.metaVideo(getApplication(), it) } ?: Metadati.meta(getApplication(), x.uri, x.cartella)
            db.salvaMeta(x.id, m)
        }
    }
    fun impostaSesso(id: Long, maschio: Float?) = op { db.impostaSesso(id, maschio) }
    fun impostaCerchie(id: Long, cerchie: Collection<String>) = op { db.impostaCerchie(id, cerchie) }
    fun impostaSocial(id: Long, social: List<String>) = op { db.impostaSocial(id, social) }
    fun rinominaCerchia(vecchio: String, nuovo: String?) = op { db.rinominaCerchia(vecchio, nuovo) }
    fun membriCerchia(cerchia: String, dentro: Set<Long>) { val l = persone.value; op { db.membriCerchia(cerchia, dentro, l) } }
    fun impostaCopertina(personaId: Long, voltoId: Long) = op { db.impostaCopertina(personaId, voltoId) }
    fun copertinaDaFoto(personaId: Long, fotoId: Long) = op { db.copertinaDaFoto(personaId, fotoId) }
    fun impostaSessoVolto(voltoId: Long, maschio: Float?) = op { db.impostaSessoVolto(voltoId, maschio) }
    suspend fun sessoVolto(voltoId: Long) = withContext(Dispatchers.IO) { runCatching { db.sessoVolto(voltoId) }.getOrNull() }
    fun impostaEtaVolto(voltoId: Long, min: Float?, max: Float?) = op { db.impostaEtaVolto(voltoId, min, max) }
    suspend fun etaVolto(voltoId: Long) = withContext(Dispatchers.IO) { runCatching { db.etaVolto(voltoId) }.getOrNull() }

    suspend fun voltiFoto(fotoId: Long): List<VoltoInfo> = withContext(Dispatchers.IO) { runCatching { db.voltiFoto(fotoId) }.getOrDefault(emptyList()) }

    /** Somiglianza di ogni persona rispetto a un singolo volto */
    suspend fun somiglianzeVolto(voltoId: Long): Map<Long, Float> = withContext(Dispatchers.IO) {
        runCatching {
            val v = db.vettoreVolto(voltoId) ?: return@runCatching emptyMap<Long, Float>()
            db.centri().mapValues { dot(v, it.value).coerceIn(0f, 1f) }
        }.getOrDefault(emptyMap())
    }

    fun assegnaVolto(voltoId: Long, personaId: Long, nome: String?) = op {
        db.assegnaVolto(voltoId, personaId)
        messaggio.value = when {
            personaId == Db.ESCLUSO -> "Volto tolto dal gruppo"
            nome != null -> "Volto spostato in «$nome»"
            else -> "Volto spostato. Dai un nome al gruppo perché lo spostamento resti anche dopo un ricalcolo."
        }
    }

    fun associa(lista: List<FotoIdx>, p: Persona) = op {
        val n = db.associa(lista.map { it.id }, p.id)
        messaggio.value = if (n == 0) "Già presenti in «${p.nome}»" else "Aggiunte ${foto(n)} a «${p.nome}»"
    }

    fun nuovaPersonaConFoto(lista: List<FotoIdx>, nome: String) = op {
        db.nuovaPersonaConFoto(lista.map { it.id }, nome); messaggio.value = "Creata la persona «${nome.trim()}» con ${foto(lista.size)}"
    }

    fun spostaFoto(lista: List<Long>, da: Long, a: Persona) = op {
        db.spostaFoto(lista, da, a.id)
        messaggio.value = "Spostate ${foto(lista.size)} in «${a.nome ?: "gruppo senza nome"}»" +
            if (a.nome == null) ". Dai un nome al gruppo perché resti anche dopo un ricalcolo." else ""
    }

    fun nuovaPersonaDaFoto(lista: List<Long>, da: Long, nome: String) = op {
        db.nuovaPersonaDaFoto(lista, da, nome); messaggio.value = "Spostate ${foto(lista.size)} nella nuova persona «${nome.trim()}»"
    }

    fun escludiFoto(lista: List<Long>, persona: Long) = op {
        for (f in lista) db.escludi(f, persona); messaggio.value = "Tolte ${foto(lista.size)} dal gruppo"
    }

    /** Somiglianza delle persone rispetto ai volti selezionati (media dei vettori) */
    suspend fun somiglianzeFoto(lista: List<Long>, persona: Long): Map<Long, Float> = withContext(Dispatchers.IO) {
        runCatching {
            val v = db.vettoriFotoPersona(lista, persona)
            if (v.isEmpty()) return@runCatching emptyMap<Long, Float>()
            val m = FloatArray(v[0].size)
            for (e in v) for (i in e.indices) m[i] += e[i]
            normalizza(m)
            db.centri().filterKeys { it != persona }.mapValues { dot(m, it.value).coerceIn(0f, 1f) }
        }.getOrDefault(emptyMap())
    }

    fun esporta(uri: android.net.Uri) {
        val ctx = getApplication<Application>()
        sfondo("Esportazione…") {
            val (p, f) = ctx.contentResolver.openOutputStream(uri)!!.use { out -> Scambio.esporta(ctx, out) { lavoro.value = it } }
            "File pronto: $p persone e correzioni di ${foto(f)}. Ora puoi condividerlo."
        }
    }

    fun importa(uri: android.net.Uri) {
        val ctx = getApplication<Application>()
        sfondo("Importazione…") {
            val e = ctx.contentResolver.openInputStream(uri)!!.use { inp -> Scambio.importa(ctx, inp) { lavoro.value = it } }
            "Importate ${e.persone} persone (${e.nuove} nuove), correzioni su ${foto(e.foto)}" +
                (if (e.fotoNonTrovate > 0) " (${e.fotoNonTrovate} non presenti qui)" else "") +
                ", ${e.voltiRiconosciuti} volti riconosciuti"
        }
    }

    fun rimuoviAssociazione(voltoId: Long) = op { db.rimuoviVolto(voltoId); messaggio.value = "Foto tolta dalla persona" }

    fun nuovaPersonaDaVolto(voltoId: Long, nome: String) = op {
        db.nuovaPersonaDaVolto(voltoId, nome); messaggio.value = "Creata la persona «${nome.trim()}»"
    }

    /** [ampiezza] 0 = solo volti molto simili … 1 = ricerca larga (più proposte, più errori) */
    suspend fun proposte(personaId: Long, ampiezza: Float = 0.3f, massimo: Int = 80, conScartati: Boolean = false): List<Db.Proposta> = withContext(Dispatchers.IO) {
        // 0 = molto stretto (più severo della soglia dei gruppi), 1 = molto largo
        val alto = (Impostazioni.soglia(getApplication()) + 0.1f).coerceAtMost(0.9f); val basso = 0.2f
        val l = runCatching { db.proposte(personaId, alto - (alto - basso) * ampiezza, massimo, conScartati) }.getOrDefault(emptyList())
        // prima le foto che si possono vedere ora (unità collegate o memoria del telefono)
        val collegate = Unita.uuidCollegati(getApplication())
        val ctx = getApplication<Application>()
        for (x in l) {
            val s = x.uri.toString()
            if (s.startsWith("content://com.android.externalstorage.documents/tree/")) {
                val vol = Uri.decode(s.substringAfter("/tree/").substringBefore('/')).substringBefore(':')
                x.raggiungibile = vol in collegate || vol == "primary" ||
                    java.io.File(java.io.File(ctx.filesDir, "volti"), "${x.voltoId}.jpg").exists()
            }
        }
        l.sortedWith(compareByDescending<Db.Proposta> { it.raggiungibile }.thenByDescending { it.sim })
    }
    val totaleProposte get() = db.totaleProposte
    /** [rigore] 0 = solo i volti molto diversi dal gruppo … 1 = anche quelli abbastanza simili */
    suspend fun dubbi(personaId: Long, rigore: Float, quanti: Int, ancheConfermati: Boolean): List<Db.Proposta> = withContext(Dispatchers.IO) {
        val s = Impostazioni.soglia(getApplication())
        runCatching { db.dubbi(personaId, (s - 0.05f) + 0.3f * rigore, quanti, ancheConfermati) }.getOrDefault(emptyList())
    }
    fun confermaVolti(volti: List<Long>, personaId: Long) = viewModelScope.launch(Dispatchers.IO) { runCatching { db.confermaVolti(volti, personaId) } }
    fun togliVolti(volti: List<Long>, personaId: Long) = op { db.togliVolti(volti, personaId) }
    /** foto di una persona lette dal database: per la sua scheda quando l'elenco completo non è (ancora) in memoria */
    suspend fun testoFoto(id: Long) = withContext(Dispatchers.IO) { runCatching { db.testoFoto(id) }.getOrDefault("") }
    suspend fun fotoDiPersona(id: Long): List<FotoIdx> = withContext(Dispatchers.IO) { runCatching { db.caricaFoto(id) }.getOrDefault(emptyList()) }
    suspend fun statoVolti() = withContext(Dispatchers.IO) { runCatching { db.statoVolti() }.getOrNull() }
    suspend fun fuoriGruppi(tipi: Set<Int>, rif: Long?, quanti: Int, setaccio: Setaccio = Setaccio()): List<Db.Proposta> = withContext(Dispatchers.IO) {
        runCatching { db.fuoriGruppi(tipi, rif, quanti, setaccio) }.getOrElse { Registro.scrivi(getApplication(), "Setaccio", it); emptyList() }
    }
    suspend fun opzioniSetaccio(tipi: Set<Int>, disco: String?) = withContext(Dispatchers.IO) { runCatching { db.opzioniSetaccio(tipi, disco) }.getOrNull() }
    fun nonVolti(volti: List<Long>, cosa: String?) = op {
        db.nonVolti(volti, cosa)
        messaggio.value = (if (volti.size == 1) "Segnato come non volto" else "${volti.size} segnati come non volti") + (cosa?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
    }
    fun ripristinaVolti(volti: List<Long>) = op { db.ripristinaVolti(volti) }
    suspend fun coseNonVolto() = withContext(Dispatchers.IO) { runCatching { db.coseNonVolto() }.getOrDefault(emptyList()) }
    fun confermaProposte(volti: List<Long>, personaId: Long) = op { db.assegnaVolti(volti, personaId) }
    fun spostaProposte(volti: List<Long>, personaId: Long?, nuovoNome: String?, daRifiutare: Long) = op {
        db.spostaProposte(volti, personaId, nuovoNome, daRifiutare)
        messaggio.value = "${volti.size} volti spostati in «" + (nuovoNome?.trim() ?: persone.value.firstOrNull { it.id == personaId }?.nome ?: "gruppo senza nome") + "»"
    }
    /** Gruppi di foto uguali: candidati dal database, poi confermati confrontando le immagini ridotte (impronta dHash) */
    suspend fun doppioni(avanza: (Int, Int) -> Unit): List<List<Db.Doppio>> = withContext(Dispatchers.IO) {
        val ctx = getApplication<Application>()
        val cand = runCatching { db.candidatiDoppi() }.getOrDefault(emptyList())
        val out = ArrayList<List<Db.Doppio>>()
        for ((i, g) in cand.withIndex()) {
            if (i % 10 == 0) withContext(Dispatchers.Main) { avanza(i, cand.size) }
            val impronte = g.associateWith { d -> runCatching { impronta(caricaBitmap(ctx, d.uri, 96)) }.getOrNull() }
            val resti = g.filter { impronte[it] != null }.toMutableList()
            while (resti.size >= 2) {
                val a = resti.removeAt(0)
                val uguali = resti.filter { java.lang.Long.bitCount(impronte[a]!! xor impronte[it]!!) <= 4 }
                if (uguali.isNotEmpty()) { out += listOf(a) + uguali; resti.removeAll(uguali.toSet()) }
            }
        }
        out
    }

    /** impronta di 64 bit: differenze di luminosità su una griglia 9×8 (uguale per copie ridimensionate o ricompresse) */
    private fun impronta(b: android.graphics.Bitmap): Long {
        val s = android.graphics.Bitmap.createScaledBitmap(b, 9, 8, true)
        var h = 0L; var k = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            fun lum(p: Int) = ((p shr 16) and 255) * 3 + ((p shr 8) and 255) * 6 + (p and 255)
            if (lum(s.getPixel(x, y)) > lum(s.getPixel(x + 1, y))) h = h or (1L shl k)
            k++
        }
        if (s !== b) s.recycle(); b.recycle()
        return h
    }

    fun unisciCopie(principale: Long, copie: List<Long>) = op { db.unisciCopie(principale, copie) }
    fun separaCopie(principale: Long) = op { db.separaCopie(principale); messaggio.value = "Copie separate: tornano foto distinte" }
    fun segnaDiversi(ids: List<Long>) = viewModelScope.launch(Dispatchers.IO) { runCatching { db.segnaDiversi(ids) } }
    suspend fun identiche(ids: Collection<Long>) = withContext(Dispatchers.IO) { runCatching { db.identiche(ids) }.getOrDefault(emptyMap()) }
    suspend fun fotoIdPersona(id: Long) = withContext(Dispatchers.IO) { runCatching { db.fotoIdPersona(id) }.getOrDefault(emptyList()) }
    /** percorso leggibile di un file: nome del disco + percorso relativo, oppure album della galleria */
    fun percorsoDi(c: Db.Copia): String = c.cartella?.let { nomeCartella(it) + "/" + (Portatile.relativo(it, c.uri) ?: c.nome) } ?: ("Galleria del telefono/" + c.album + "/" + c.nome)
    fun discoDi(c: Db.Copia): String = c.cartella?.let { nomeCartella(it) } ?: "Galleria del telefono"
    fun relativoDi(c: Db.Copia): String = c.cartella?.let { Portatile.relativo(it, c.uri) ?: c.nome } ?: (c.album + "/" + c.nome)
    suspend fun copieDi(principale: Long) = withContext(Dispatchers.IO) { runCatching { db.copieDi(principale) }.getOrDefault(emptyList()) }

    fun rifiutaProposta(voltoId: Long, personaId: Long) = viewModelScope.launch(Dispatchers.IO) { runCatching { db.rifiuta(voltoId, personaId) } }

    /** Somiglianza (0..1) di ogni altra persona rispetto a [id], dai vettori dei volti */
    suspend fun somiglianze(id: Long): Map<Long, Float> = withContext(Dispatchers.IO) {
        runCatching {
            val c = db.centri()
            val mio = c[id] ?: return@runCatching emptyMap<Long, Float>()
            c.filterKeys { it != id }.mapValues { dot(mio, it.value).coerceIn(0f, 1f) }
        }.getOrDefault(emptyMap())
    }
    fun nascondi(id: Long, s: Boolean) = op { db.nascondi(id, s) }
    fun unisci(dest: Long, src: Long) = op { db.unisci(dest, src) }
    fun escludi(fotoId: Long, personaId: Long) = op { db.escludi(fotoId, personaId) }
    fun salvaEtichette(fotoId: Long, manuali: List<String>, rimosse: Set<String>) = op { db.etichetteManuali(fotoId, manuali, rimosse) }

    val cartelle = MutableStateFlow(Impostazioni.cartelle(app))

    /** Unità USB collegate non ancora aggiunte (uuid, nome, intent del selettore già posizionato sull'unità) */
    data class UnitaNuova(val uuid: String, val nome: String, val intent: android.content.Intent)
    val unitaNuove = MutableStateFlow<List<UnitaNuova>>(emptyList())

    fun aggiornaUnita() {
        val ctx = getApplication<Application>()
        Unita.aggiorna(ctx)
        unitaNuove.value = Unita.daProporre(ctx).map { UnitaNuova(it.uuid!!, it.getDescription(ctx), it.createOpenDocumentTreeIntent()) }
        cartelle.value = Impostazioni.cartelle(ctx)
    }

    fun rifiutaUnita(uuid: String) {
        Unita.rifiuta(getApplication(), uuid); aggiornaUnita()
    }

    suspend fun impronte(): Map<String, Pair<Int, Int>> = withContext(Dispatchers.IO) { runCatching { db.impronte() }.getOrDefault(emptyMap()) }
    suspend fun fotoPerCartella(): Map<String, Int> = withContext(Dispatchers.IO) { runCatching { db.fotoPerCartella() }.getOrDefault(emptyMap()) }

    fun aggiungiCartella(uri: android.net.Uri) {
        val ctx = getApplication<Application>()
        val rw = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, rw) }
            .onFailure { runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        // stessa cartella già presente (es. per dare il permesso di scrittura): niente doppione, niente rianalisi
        val id = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        val gia = Impostazioni.cartelle(ctx).firstOrNull { it == uri.toString() ||
            runCatching { android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(it)) }.getOrNull() == id }
        if (gia != null) {
            if (gia != uri.toString()) runCatching { ctx.contentResolver.takePersistableUriPermission(android.net.Uri.parse(gia), rw) }
            Portatile.cancellaErrore(ctx, gia)
            cartelle.value = Impostazioni.cartelle(ctx)
            Indicizzatore.avvia(ctx)
            return
        }
        val nuove = Impostazioni.cartelle(ctx) + uri.toString()
        Impostazioni.setCartelle(ctx, nuove); cartelle.value = nuove
        Indicizzatore.avvia(ctx, sostituisci = true)
        aggiornaUnita()
    }

    fun rimuoviCartella(tree: String) {
        val ctx = getApplication<Application>()
        val nuove = Impostazioni.cartelle(ctx) - tree
        Impostazioni.setCartelle(ctx, nuove); cartelle.value = nuove
        runCatching { ctx.contentResolver.releasePersistableUriPermission(android.net.Uri.parse(tree), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        op { db.rimuovi(db.fotoEsterne().filterValues { it == tree }.keys) }
    }

    fun ricalcolaGruppi() {
        if (ricalcolo.value) return
        ricalcolo.value = true
        viewModelScope.launch {
            withContext(Dispatchers.Default) { Raggruppa.esegui(getApplication(), completo = true) }
            ricalcolo.value = false
            ricarica()
        }
    }

    fun azzeraEReindicizza() {
        val ctx = getApplication<Application>()
        Indicizzatore.ferma(ctx)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { db.azzera() }
            ricarica()
            Indicizzatore.avvia(ctx, sostituisci = true)
        }
    }

    // ------------------------------------------------------------ copia / sposta / elimina

    val consenso = MutableStateFlow<Consenso?>(null)
    val lavoro = MutableStateFlow<String?>(null)
    val messaggio = MutableStateFlow<String?>(null)
    val cartelleGalleria = MutableStateFlow<List<CartellaGalleria>>(emptyList())

    fun caricaCartelleGalleria() {
        viewModelScope.launch {
            cartelleGalleria.value = withContext(Dispatchers.IO) { runCatching { Operazioni.cartelleGalleria(getApplication()) }.getOrDefault(emptyList()) }
        }
    }

    private fun sfondo(testo: String, blocco: suspend () -> String?) {
        viewModelScope.launch {
            lavoro.value = testo
            val m = withContext(Dispatchers.IO) { runCatching { blocco() }.getOrElse { "Errore: ${it.message}" } }
            lavoro.value = null
            if (m != null) messaggio.value = m
            ricarica()
        }
    }

    private fun foto(n: Int) = if (n == 1) "1 foto" else "$n foto"

    fun esegui(tipo: TipoOp, lista: List<FotoIdx>, dest: Destinazione? = null) {
        val ctx = getApplication<Application>()
        if (lista.isEmpty()) return
        val gall = lista.filter { it.cartella == null }
        val est = lista.filter { it.cartella != null }
        when (tipo) {
            TipoOp.COPIA -> sfondo("Copia in corso…") {
                var ok = 0
                for (f in lista) if (runCatching { Operazioni.copia(ctx, db, f, dest!!) }.getOrNull() != null) ok++
                "Copiate ${foto(ok)} in ${dest!!.descrizione()}" + if (ok < lista.size) " (${lista.size - ok} non riuscite)" else ""
            }

            TipoOp.CESTINO, TipoOp.ELIMINA -> {
                if (est.isNotEmpty()) sfondo("Eliminazione…") {
                    val eliminate = est.filter { Operazioni.eliminaEsterna(ctx, it) }
                    db.rimuovi(eliminate.map { it.id })
                    val nota = if (eliminate.size < est.size) " (alcune unità sono in sola lettura: riaggiungi la cartella)" else ""
                    if (gall.isEmpty()) "Eliminate ${foto(eliminate.size)}$nota" else null
                }
                if (gall.isNotEmpty()) {
                    val pi = if (tipo == TipoOp.CESTINO) Operazioni.richiestaCestino(ctx, gall) else Operazioni.richiestaEliminazione(ctx, gall)
                    if (pi != null) consenso.value = Consenso(pi, {
                        op { db.rimuovi(gall.map { it.id }) }
                        messaggio.value = (if (tipo == TipoOp.CESTINO) "Spostate nel cestino " else "Eliminate ") + foto(lista.size)
                    })
                }
            }

            TipoOp.SPOSTA -> {
                val d = dest ?: return
                if (d is Destinazione.Galleria && gall.isNotEmpty()) {
                    // stesso telefono: si cambia solo la cartella, l'indice resta valido
                    val pi = Operazioni.richiestaScrittura(ctx, gall) ?: return
                    consenso.value = Consenso(pi, {
                        sfondo("Spostamento…") {
                            var ok = gall.count { runCatching { Operazioni.spostaInGalleria(ctx, db, it, d) }.getOrDefault(false) }
                            for (f in est) if (runCatching { Operazioni.copia(ctx, db, f, d) }.getOrNull() != null && Operazioni.eliminaEsterna(ctx, f)) {
                                db.rimuovi(listOf(f.id)); ok++
                            }
                            "Spostate ${foto(ok)} in ${d.descrizione()}"
                        }
                    })
                } else {
                    // verso un'altra unità: copia, poi elimina gli originali (per la galleria serve conferma)
                    sfondo("Spostamento…") {
                        val copiate = lista.filter { runCatching { Operazioni.copia(ctx, db, it, d) }.getOrNull() != null }
                        val estOk = copiate.filter { it.cartella != null && Operazioni.eliminaEsterna(ctx, it) }
                        db.rimuovi(estOk.map { it.id })
                        val gallCopiate = copiate.filter { it.cartella == null }
                        val pi = Operazioni.richiestaEliminazione(ctx, gallCopiate)
                        if (pi != null) {
                            consenso.value = Consenso(pi, {
                                op { db.rimuovi(gallCopiate.map { it.id }) }
                                messaggio.value = "Spostate ${foto(copiate.size)} in ${d.descrizione()}"
                            }, { messaggio.value = "Copiate in ${d.descrizione()}, ma gli originali non sono stati eliminati" })
                            null
                        } else "Spostate ${foto(copiate.size)} in ${d.descrizione()}"
                    }
                }
            }
        }
    }
}
