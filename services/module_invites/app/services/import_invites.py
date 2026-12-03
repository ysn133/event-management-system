"""Lecture d'un CSV UTF-8 avec les mêmes règles que la création d'un invité."""

import csv
import io

from pydantic import ValidationError

from app.core.exceptions import BadRequestError
from app.schemas.import_invites import LIGNES_CSV_MAX, TAILLE_CSV_MAX, LigneImportInvite
from app.schemas.invite import InviteCreate


def lire_invites_csv(contenu: str) -> list[tuple[LigneImportInvite, InviteCreate | None]]:
    try:
        taille = len(contenu.encode("utf-8"))
    except UnicodeError as erreur:
        raise BadRequestError("CSV_ILLISIBLE", "Enregistrez le fichier en CSV UTF-8.") from erreur
    if taille > TAILLE_CSV_MAX:
        raise BadRequestError("CSV_TROP_VOLUMINEUX", "Le fichier CSV ne doit pas dépasser 256 Ko.")
    if "\x00" in contenu:
        raise BadRequestError("CSV_ILLISIBLE", "Enregistrez le fichier en CSV UTF-8.")
    contenu = contenu.removeprefix("\ufeff")
    entete = contenu.partition("\n")[0].partition("\r")[0]
    lecteur = csv.reader(io.StringIO(contenu, newline=""), delimiter=";" if ";" in entete else ",", strict=True)
    lignes: list[tuple[LigneImportInvite, InviteCreate | None]] = []
    try:
        colonnes = [champ.strip().lower() for champ in next(lecteur, [])]
        if ("nom" not in colonnes or len(colonnes) != len(set(colonnes))
                or not set(colonnes) <= {"nom", "email", "telephone"}):
            raise BadRequestError("CSV_ENTETE_INVALIDE", "Utilisez les colonnes nom, email, telephone du modèle CSV.")
        while True:
            numero = lecteur.line_num + 1
            valeurs = next(lecteur, None)
            if valeurs is None:
                break
            if not any(champ.strip() for champ in valeurs):
                continue
            if len(lignes) >= LIGNES_CSV_MAX:
                raise BadRequestError("CSV_TROP_DE_LIGNES", f"Limite : {LIGNES_CSV_MAX} invités par fichier.")
            champs = {cle: valeur.strip() for cle, valeur in zip(colonnes, valeurs)}
            ligne = LigneImportInvite(
                ligne=numero, nom=champs.get("nom", "")[:150], email=champs.get("email", "")[:254] or None,
                telephone=champs.get("telephone", "")[:20] or None,
                statut="INVALIDE", message="Le nombre de colonnes ne correspond pas à l’en-tête.",
            )
            invite = None
            if len(valeurs) == len(colonnes):
                try:
                    invite = InviteCreate.model_validate(champs)
                except ValidationError as erreur:
                    detail = erreur.errors()[0]
                    if detail["loc"] == ("nom",):
                        ligne.message = "Le nom est obligatoire (150 caractères maximum)."
                    else:
                        ligne.message = str(detail.get("ctx", {}).get("error", "Adresse e-mail ou téléphone trop long."))
                else:
                    ligne.statut, ligne.message = "NOUVEAU", "Nouvel invité"
            lignes.append((ligne, invite))
    except csv.Error as erreur:
        raise BadRequestError("CSV_ILLISIBLE", f"CSV mal formé près de la ligne {lecteur.line_num}.") from erreur
    if not lignes:
        raise BadRequestError("CSV_VIDE", "Le fichier ne contient aucun invité.")
    return lignes
