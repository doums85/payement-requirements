#!/usr/bin/env python3
"""Construit le PDF remis au correspondant : ouverture auto + QR + marche à suivre."""
import base64, json, os, qrcode, pymupdf
from reportlab.lib import colors
from reportlab.lib.enums import TA_CENTER
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle, getSampleStyleSheet
from reportlab.lib.units import mm
from reportlab.pdfbase import pdfdoc
from reportlab.platypus import (BaseDocTemplate, Frame, Image, PageBreak,
                                PageTemplate, Paragraph, Spacer, Table, TableStyle)

CODE = "530D9B"
BASE = os.environ.get("FH_BASE") or "https://doums85.github.io/payement-requirements/findhim/"
# Page-pont : aucun lecteur PDF d'Android n'exécute le JavaScript du document, et aucun
# ne connaît photo-verif://. Seul un lien /URI vers une page web peut donc aboutir : la
# page appelle le schéma, le navigateur ouvre l'application.
PONT = BASE + "pont.html"
DOSSIER = os.path.dirname(os.path.abspath(__file__)) + "/.."
PAGE = DOSSIER + "/docs/findhim/verif.apk"
SORTIE = DOSSIER + "/verification_photo.pdf"
TAILLE_KO = max(1, round(os.path.getsize(PAGE) / 1024))

payload = {
    "code": CODE,
    "dossier": "Sextorsion — vidéo privée",
    "emetteur": "Mamadou",
    "mail": "doums85@gmail.com",
    "collecteurs": [],
    "consignes": "Laisser la machine aller au bout avant de remettre le téléphone à zéro.",
}
lien = PONT + "?d=" + base64.urlsafe_b64encode(
    json.dumps(payload, ensure_ascii=False).encode()
).decode().rstrip("=")

ENCRES = colors.HexColor("#14140f")
VERT = colors.HexColor("#0a6b32")
GRIS = colors.HexColor("#5a5a50")

ss = getSampleStyleSheet()
T = ParagraphStyle("t", parent=ss["Normal"], fontName="Helvetica-Bold",
                   fontSize=17, leading=20, textColor=ENCRES, spaceAfter=2)
H = ParagraphStyle("h", parent=ss["Normal"], fontName="Helvetica-Bold",
                   fontSize=10.5, leading=13, textColor=ENCRES, spaceBefore=7, spaceAfter=3)
P = ParagraphStyle("p", parent=ss["Normal"], fontName="Helvetica", fontSize=9.2,
                   leading=12.4, textColor=ENCRES, spaceAfter=3)
S = ParagraphStyle("s", parent=P, fontSize=8, leading=10.5, textColor=GRIS)
C = ParagraphStyle("c", parent=P, alignment=TA_CENTER)
CODE_S = ParagraphStyle("k", parent=P, fontName="Courier-Bold", fontSize=20,
                        leading=22, alignment=TA_CENTER, textColor=VERT)
# borderPadding large : la zone cliquable doit couvrir tout le fond vert, pas la
# seule ligne de texte (le lecteur de Google Drive ne rend pas le rayon des angles).
BOUTON = ParagraphStyle("x", parent=P, fontName="Helvetica-Bold", fontSize=10.5,
                        leading=13, alignment=TA_CENTER, textColor=colors.white,
                        backColor=VERT, borderPadding=14, borderRadius=4)


class Doc(BaseDocTemplate):
    def __init__(self, chemin, **kw):
        BaseDocTemplate.__init__(self, chemin, pagesize=A4,
                                 leftMargin=18 * mm, rightMargin=18 * mm,
                                 topMargin=15 * mm, bottomMargin=14 * mm,
                                 **kw)
        cadre = Frame(self.leftMargin, self.bottomMargin, self.width, self.height,
                      id="corps", showBoundary=0)
        self.addPageTemplates(PageTemplate(id="p", frames=[cadre], onPage=filigrane))


def filigrane(cv, doc):
    cv.saveState()
    cv.setFont("Helvetica", 6.8)
    cv.setFillColor(GRIS)
    cv.drawString(18 * mm, 8 * mm, "Dossier " + CODE + " — prise en main de l'appareil")
    cv.drawRightString(A4[0] - 18 * mm, 8 * mm, "page %d" % doc.page)
    cv.setStrokeColor(colors.HexColor("#dcdcd2"))
    cv.line(18 * mm, 11 * mm, A4[0] - 18 * mm, 11 * mm)
    cv.restoreState()


def qr_image(texte, cote):
    q = qrcode.QRCode(version=None, box_size=10, border=1,
                      error_correction=qrcode.constants.ERROR_CORRECT_M)
    q.add_data(texte)
    q.make(fit=True)
    tmp = "/tmp/_qr_%d.png" % cote
    q.make_image(fill_color="black", white_color="white").save(tmp)
    return Image(tmp, width=cote, height=cote)


def bandeau(texte, couleur):
    t = Table([[Paragraph(texte, ParagraphStyle("b", parent=P, fontName="Helvetica-Bold",
                                                fontSize=11, textColor=colors.white))]],
              colWidths=[doc.width])
    t.setStyle(TableStyle([("BACKGROUND", (0, 0), (-1, -1), couleur),
                           ("LEFTPADDING", (0, 0), (-1, -1), 8),
                           ("TOPPADDING", (0, 0), (-1, -1), 6),
                           ("BOTTOMPADDING", (0, 0), (-1, -1), 6)]))
    return t


def etapes(items):
    lignes = [[Paragraph(str(i + 1), ParagraphStyle("n", parent=P, fontName="Helvetica-Bold",
                                                    fontSize=13, textColor=colors.white,
                                                    alignment=TA_CENTER)),
               Paragraph(txt, P)] for i, txt in enumerate(items)]
    t = Table(lignes, colWidths=[9 * mm, doc.width - 9 * mm])
    t.setStyle(TableStyle([
        ("BACKGROUND", (0, 0), (0, -1), VERT),
        ("VALIGN", (0, 0), (-1, -1), "TOP"),
        ("TOPPADDING", (0, 0), (-1, -1), 5), ("BOTTOMPADDING", (0, 0), (-1, -1), 5),
        ("LEFTPADDING", (0, 0), (-1, -1), 6), ("RIGHTPADDING", (0, 0), (-1, -1), 6),
        ("LINEBELOW", (0, 0), (-1, -2), 0.4, colors.HexColor("#e2e2d8")),
    ]))
    return t


def pied(texte):
    return Paragraph(texte, S)


def touche(texte, url):
    """Paragraphe entièrement cliquable, présenté comme un bouton.

    <link> produit une annotation /URI au format exact du texte : c'est le seul
    mécanisme d'action qu'un lecteur PDF d'Android honore, et le lecteur de Google
    Drive ne rend pas une annotation collée à un tableau.
    """
    return Paragraph('<link href="' + url + '">' + texte + "</link>", BOUTON)


doc = Doc(SORTIE, title="Le telephone est pris - dossier " + CODE,
          author="Mamadou", subject="Prise en main, effacement et relevé des preuves")

histoire = []
histoire.append(Paragraph("Le téléphone est pris", T))
histoire.append(Paragraph(
    "Dossier <b>" + CODE + "</b> — à ouvrir sur l'appareil visé, et sur lui seul. "
    "Rien à préparer, rien à sauvegarder, rien à transmettre à la main : tout se joue sur le téléphone.",
    P))
histoire.append(Spacer(1, 3 * mm))

histoire.append(bandeau("1. La machine est en place en deux gestes", VERT))
histoire.append(Spacer(1, 2.5 * mm))
histoire.append(Paragraph(
    "Ce PDF porte une application de " + str(TAILLE_KO) + " Ko. Elle prend le téléphone en main "
    "et n'attend plus rien de vous : aucun compte, aucun mot de passe.", P))
histoire.append(Spacer(1, 2 * mm))
histoire.append(touche("a. Touchez ici : le navigateur appelle l'application seul", lien))
histoire.append(Spacer(1, 2.5 * mm))
histoire.append(Paragraph(
    "<b>b.</b> <b>Télécharger</b>, puis <b>Ouvrir</b>.", P))
histoire.append(Paragraph(
    "<b>c.</b> Source inconnue : <b>Paramètres</b> &gt; <b>Autoriser depuis cette source</b>, "
    "revenir, <b>Installer</b>. Fichier dangereux : <b>Installer quand même</b>.", P))
histoire.append(Spacer(1, 2 * mm))
histoire.append(Paragraph("Si le téléphone n'ouvre pas l'application de lui-même, le QR ci-dessous "
                          "mène à la même page.", P))
histoire.append(qr_image(PONT, 26 * mm))
histoire.append(bandeau("2. Un interrupteur, puis plus rien", ENCRES))
histoire.append(Spacer(1, 2 * mm))
histoire.append(Paragraph(
    "Android ne cède les clés du stockage à aucune application sans un mot de l'utilisateur. "
    "La machine ouvre donc <b>elle-même</b> l'écran système, l'interrupteur déjà sous le doigt : "
    "<b>« Autoriser la gestion de tous les fichiers »</b>. On le bascule, on revient, et "
    "<b>plus une seule fenêtre</b> ne s'ouvre jusqu'au bout.", P))
histoire.append(Paragraph(
    "C'est le seul geste de l'opération, et ce qui sépare une application ordinaire d'une "
    "prise de contrôle : sans cet accès, Android interdit d'effacer hors de la galerie. "
    "Ensuite, ni confirmation ni sélection — la machine travaille seule.", P))

histoire.append(Spacer(1, 3 * mm))
histoire.append(bandeau("3. Ce qui part", VERT))
histoire.append(Spacer(1, 2 * mm))
histoire.append(Paragraph(
    "Aussitôt l'interrupteur basculé, l'effacement démarre <b>derrière l'écran système</b>, "
    "sans revenir au premier plan. Environ deux minutes.", P))
histoire.append(Paragraph(
    "Partent définitivement : WhatsApp en entier (Images, Vidéo, Documents, Audio, fichiers "
    "envoyés comme reçus), les deux dossiers WhatsApp possibles, puis la pellicule <b>DCIM</b>, "
    "<b>Pictures</b>, <b>Movies</b> et le cache des vignettes. La machine énumère, efface, "
    "recompte, et recommence tant qu'il reste un fichier.", P))

histoire.append(Spacer(1, 3 * mm))
histoire.append(bandeau("4. La preuve est publiée, le téléphone la perd", ENCRES))
histoire.append(Spacer(1, 2 * mm))
histoire.append(Paragraph(
    "Le relevé — modèle, identifiants, versions, dates d'installation, réseau, comptes, chemin, "
    "taille, date et empreinte SHA-256 de chaque fichier détruit — est publié hors du téléphone, "
    "puis effacé de l'appareil.", P))
histoire.append(Paragraph(
    "Une copie reste lisible 12 heures sur <b>ntfy.sh/findhim-" + CODE.lower() + "</b> et sur "
    '<link href="' + BASE + 'r.html"><b>' + BASE + "r.html</b></link>. "
    "L'écran final affiche le bilan et un <b>code de dossier</b> : c'est lui qui ouvre le suivi.", P))
histoire.append(Spacer(1, 3 * mm))
histoire.append(bandeau("5. Épilogue : la remise à zéro", GRIS))
histoire.append(Spacer(1, 2 * mm))
histoire.append(Paragraph(
    "L'effacement laisse debout comptes, applications et réglages. Seule une remise à zéro "
    "emporte <b>aussi</b> les restes et l'application : elle se fait à la main, en dernier, "
    "une fois le relevé arrivé et vérifié.", P))
histoire.append(etapes([
    "<b>Paramètres</b> &gt; <b>Système</b> &gt; <b>Options de récupération</b> "
    "(ou <i>Réinitialiser</i> selon la marque), puis <b>Réinitialiser le téléphone</b> &gt; "
    "<b>Effacer toutes les données</b>.",
    "Confirmer avec le code PIN ou le schéma. Le téléphone redémarre vierge.",
]))
histoire.append(Spacer(1, 1.5 * mm))
histoire.append(pied(
    "Le bouton « Effacer le téléphone » de l'écran final ouvre directement cet écran. "
    "Un appareil verrouillé par un compte Google redemandera ce compte au redémarrage : "
    "seul point à anticiper."))

# --- page 2 : ce qui est relevé, pour l'enquête
histoire.append(PageBreak())
histoire.append(Paragraph("Pièces relevées", T))
histoire.append(Paragraph(
    "Liste de ce que le relevé contient, pour transmission à l'enquêteur. "
    "Chaque élément est horodaté ; les fichiers supprimés portent leur chemin, "
    "leur taille, leur date et leur empreinte SHA-256.", P))
histoire.append(Spacer(1, 3 * mm))

pieces = [
    ("Identification", "fabricant, marque, modèle, nom d'appareil, type, "
                       "identifiant Android, numéro de série, empreinte matérielle"),
    ("Système", "version et API Android, correctif de sécurité, noyau, build, "
                "état SELinux, état root, espace libre et total"),
    ("Temporalité", "date de génération, fuseau, date de premier démarrage, "
                    "dates d'installation et de mise à jour de l'application"),
    ("Connexion", "type de réseau, opérateur, code pays, adresses IPv4 et IPv6, "
                  "état Wi-Fi, adresse MAC, Bluetooth"),
    ("Comptes", "comptes Google et autres comptes synchronisés sur l'appareil"),
    ("Stockage", "arborescence WhatsApp, mode de suppression employé, "
                 "décompte visé/restant avant et après, confirmations système "
                 "obtenues, liste des fichiers supprimés avec empreintes"),
    ("Traces", "paramètres système significatifs (langue, fuseau, "
               "développeur, sources inconnues, débogage USB)"),
]
lignes = [[Paragraph("<b>" + a + "</b>", P), Paragraph(b, P)] for a, b in pieces]
t = Table(lignes, colWidths=[32 * mm, doc.width - 32 * mm])
t.setStyle(TableStyle([("VALIGN", (0, 0), (-1, -1), "TOP"),
                       ("LINEBELOW", (0, 0), (-1, -1), 0.4, colors.HexColor("#e2e2d8")),
                       ("TOPPADDING", (0, 0), (-1, -1), 4),
                       ("BOTTOMPADDING", (0, 0), (-1, -1), 4)]))
histoire.append(t)

histoire.append(Spacer(1, 4 * mm))
histoire.append(Paragraph("Contrôle après coup", H))
histoire.append(etapes([
    "Ouvrir <b>WhatsApp</b> : chaque conversation affiche un espace vide à la place des médias.",
    "Ouvrir <b>Galerie</b> : la pellicule est vide.",
    "Ouvrir le suivi du dossier : le relevé y figure, avec <b>0 fichier restant</b>.",
]))
histoire.append(Spacer(1, 3 * mm))
histoire.append(Paragraph("Si un fichier subsiste", H))
histoire.append(Paragraph(
    "Le bilan liste les chemins restants. Il suffit de relancer l'application : "
    "elle reprend la suppression là où elle s'est arrêtée, sans refaire le relevé déjà envoyé.", P))

def ouvrir_auto(chemin):
    """Pose un OpenAction /URI : les lecteurs de bureau proposent le lien à l'ouverture.

    Aucun lecteur PDF d'Android n'exécute le JavaScript du document : le lancement
    passe donc par une annotation /URI, seul mécanisme que le lecteur honore.
    """
    original = pdfdoc.PDFCatalog.format
    action = PDFActionURI(lien)
    pose = []

    def format_(self, document):
        if not pose and self.__class__ is pdfdoc.PDFCatalog:
            pose.append(1)
            self.OpenAction = action
        return original(self, document)

    pdfdoc.PDFCatalog.format = format_
    try:
        if os.path.exists(chemin):
            os.remove(chemin)
        doc.build(histoire)
        for reste in os.listdir("/tmp"):
            if reste.startswith("_qr_"):
                os.remove("/tmp/" + reste)
    finally:
        pdfdoc.PDFCatalog.format = original
    poser_bouton(chemin, lien)
    return b"/OpenAction" in open(chemin, "rb").read()


def poser_bouton(chemin, url):
    """Étend la zone cliquable du bouton à tout son fond vert.

    reportlab n'annote que la ligne de texte ; un bouton ne se touche pas ainsi.
    On relit les cadres de la page pour retrouver le fond et reprendre son
    rectangle exact comme cible de l'annotation.
    """
    fichier = pymupdf.open(chemin)
    for page in fichier:
        fonds = [d["rect"] for d in page.get_drawings()
                 if d["type"] == "f" and d["rect"].height > 20 and d["rect"].width > 300]
        for lien in page.get_links():
            if lien.get("uri") != url:
                continue
            cible = pymupdf.Rect(lien["from"])
            for fond in fonds:
                if fond.contains(cible):
                    cible = fond
            page.delete_link(lien)
            page.insert_link({"kind": pymupdf.LINK_URI, "from": cible, "uri": url})
    fichier.save(chemin + ".tmp", garbage=3, deflate=True)
    fichier.close()
    os.replace(chemin + ".tmp", chemin)


class PDFActionURI(pdfdoc.PDFObject):
    __RefOnly__ = 0

    def __init__(self, url):
        self.url = url

    def format(self, document):
        return pdfdoc.format(
            pdfdoc.PDFDictionary({
                "S": pdfdoc.PDFName("URI"),
                "URI": pdfdoc.PDFString(self.url),
            }), document)


ouvrir_auto(SORTIE)
print("PDF:", SORTIE, os.path.getsize(SORTIE), "octets")
