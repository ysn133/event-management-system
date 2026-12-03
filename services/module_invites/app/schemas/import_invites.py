from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

TAILLE_CSV_MAX = 256 * 1024
LIGNES_CSV_MAX = 250


class ImportInvitesRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    csv: str = Field(min_length=1, max_length=TAILLE_CSV_MAX)
    confirmer: bool = False
    lignes: list[int] | None = Field(default=None, max_length=LIGNES_CSV_MAX)


class LigneImportInvite(BaseModel):
    ligne: int
    nom: str
    email: str | None
    telephone: str | None
    statut: Literal["NOUVEAU", "REUTILISE", "IGNORE", "INVALIDE"]
    message: str


class ImportInvitesResponse(BaseModel):
    lignes: list[LigneImportInvite]
    places_restantes: int | None
    importes: int = 0
