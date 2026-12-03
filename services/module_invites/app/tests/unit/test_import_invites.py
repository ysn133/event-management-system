import pytest

from app.core.exceptions import BadRequestError
from app.services.import_invites import lire_invites_csv


def test_parsing_csv_multiligne_et_numeros_physiques():
    lignes = lire_invites_csv('nom,email\r\n"Anne\r\nMarie",anne@example.net\r\n\r\nBob,bob@example.net\r\n')
    assert [ligne.ligne for ligne, _ in lignes] == [2, 5]
    assert lignes[0][1].nom == "Anne\r\nMarie"


@pytest.mark.parametrize("csv, code", [
    ("prenom;email\nAlice;alice@example.net", "CSV_ENTETE_INVALIDE"),
    ('nom;email\n"Alice;alice@example.net', "CSV_ILLISIBLE"),
    ("nom;email\n", "CSV_VIDE"),
    ("nom;email\n" + "A;a@example.net\n" * 251, "CSV_TROP_DE_LIGNES"),
])
def test_rejet_csv(csv, code):
    with pytest.raises(BadRequestError) as erreur:
        lire_invites_csv(csv)
    assert erreur.value.code == code


def test_validations_de_la_creation_appliquees_aux_lignes():
    lignes = lire_invites_csv("nom;email;telephone\n;alice@example.net;\nAlice;invalide;\nAlice;;0612345678\n")
    assert [ligne.statut for ligne, _ in lignes] == ["INVALIDE", "INVALIDE", "NOUVEAU"]
