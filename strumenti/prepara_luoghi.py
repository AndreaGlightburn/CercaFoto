"""Prepara luoghi.tsv.gz da GeoNames (CC BY 4.0, www.geonames.org) per la geolocalizzazione inversa offline.
Righe: id, lat, lon, nome, regione(i), paese, altri nomi (solo città >= 50.000 abitanti)."""
import gzip, re, sys, zipfile

REGIONI_IT = {
    "Abruzzo": "Abruzzo", "Basilicate": "Basilicata", "Calabria": "Calabria", "Campania": "Campania",
    "Emilia-Romagna": "Emilia-Romagna", "Friuli Venezia Giulia": "Friuli-Venezia Giulia", "Latium": "Lazio",
    "Liguria": "Liguria", "Lombardy": "Lombardia", "The Marches": "Marche", "Molise": "Molise", "Piedmont": "Piemonte",
    "Apulia": "Puglia", "Sardinia": "Sardegna", "Sicily": "Sicilia", "Tuscany": "Toscana",
    "Trentino-Alto Adige": "Trentino-Alto Adige", "Umbria": "Umbria", "Aosta Valley": "Valle d'Aosta", "Veneto": "Veneto",
}
latino = re.compile(r"^[A-Za-zÀ-ÿ' .\-]{3,30}$")

admin = {}
for r in open("admin1CodesASCII.txt", encoding="utf-8"):
    p = r.rstrip("\n").split("\t")
    if len(p) >= 3: admin[p[0]] = p[2] or p[1]

out = gzip.open("luoghi.tsv.gz", "wt", encoding="utf-8", compresslevel=9)
n = 0
with zipfile.ZipFile("cities1000.zip") as z:
    for r in z.open("cities1000.txt"):
        p = r.decode("utf-8").rstrip("\n").split("\t")
        gid, nome, asci, alt, lat, lon, fcl, fcode, cc, a1, pop = p[0], p[1], p[2], p[3], p[4], p[5], p[6], p[7], p[8], p[10], int(p[14] or 0)
        reg = admin.get(f"{cc}.{a1}", "")
        if cc == "IT" and reg in REGIONI_IT: reg = REGIONI_IT[reg] + "|" + reg
        altri = []
        if pop >= 50000:
            for a in alt.split(","):
                a = a.strip()
                if a and latino.match(a) and a.lower() not in (nome.lower(), asci.lower()) and a.lower() not in [x.lower() for x in altri]:
                    altri.append(a)
                if len(altri) >= 12: break
        if asci and asci.lower() != nome.lower(): altri.insert(0, asci)
        out.write("\t".join([gid, f"{float(lat):.4f}", f"{float(lon):.4f}", nome, reg, cc, "|".join(altri)]) + "\n")
        n += 1
out.close()
print("località:", n)
