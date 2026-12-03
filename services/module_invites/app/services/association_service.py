"""Association invité ↔ événement (une ligne ``invitations`` EN_ATTENTE, non envoyée)."""

from __future__ import annotations

import logging
from collections import defaultdict
from typing import TYPE_CHECKING, Any

from app.core.enums import StatutInvitation
from app.core.exceptions import ConflictError, NotFoundError
from app.core.security import AccessPolicy
from app.schemas.import_invites import ImportInvitesRequest, ImportInvitesResponse, LigneImportInvite
from app.schemas.invite import InviteCreate
from app.services.import_invites import lire_invites_csv
from app.services.base import BaseService, SessionLike
from app.services.capacite import places_occupees, verifier_capacite

if TYPE_CHECKING:
    from app.clients.evenement_client import EvenementClient
    from app.clients.salle_client import SalleClient
    from app.models.invite import Invite
    from app.repositories.invitation_repository import InvitationRepository
    from app.repositories.invite_repository import InviteRepository

logger = logging.getLogger(__name__)


class AssociationService(BaseService):
    def __init__(
        self,
        session: SessionLike,
        invites: InviteRepository,
        evenements: EvenementClient,
        invitations: InvitationRepository,
        salles: SalleClient,
        access: AccessPolicy | None = None,
    ) -> None:
        super().__init__(session)
        self._invites = invites
        self._evenements = evenements
        self._invitations = invitations
        self._salles = salles
        self._access = access or AccessPolicy()

    def _invite_ou_404(self, invite_id: int) -> Any:
        invite = self._invites.get(invite_id)
        if invite is None:
            raise NotFoundError("INVITE_INTROUVABLE", f"Invité {invite_id} introuvable.")
        return invite

    def _evenement_ou_404(self, evenement_id: int) -> Any:
        evenement = self._evenements.get(evenement_id)
        if evenement is None:
            raise NotFoundError("EVENEMENT_INTROUVABLE", f"Événement {evenement_id} introuvable.")
        self._access.verifier_evenement(evenement)
        return evenement

    def associer(self, evenement_id: int, invite_id: int) -> Any:
        # Event validation is outside the lock. Capacity must be fetched AFTER
        # locking: Salles uses the same event lock when it removes seats.
        self._evenement_ou_404(evenement_id)
        self._invite_ou_404(invite_id)
        if self._invitations.get_by_invite_and_event(invite_id, evenement_id) is not None:
            raise ConflictError(
                "ASSOCIATION_EXISTANTE",
                f"L'invité {invite_id} est déjà associé à l'événement {evenement_id}.",
            )
        # Le contrôle ci-dessus est un confort ; la contrainte UNIQUE (voir le dépôt) protège
        # des requêtes concurrentes.
        with self.transaction():
            # Le verrou rend « compter les places puis insérer » atomique pour cet événement.
            self._invitations.verrouiller_evenement(evenement_id)
            capacite = self._salles.capacite_evenement(evenement_id)
            verifier_capacite(capacite, places_occupees(self._invitations.compter_par_statut(evenement_id)))
            return self._invitations.add(invite_id, evenement_id)

    def invites_de_evenement(
        self, evenement_id: int, *, statut: StatutInvitation | None, limit: int, offset: int
    ) -> tuple[list[tuple[Any, Any]], int]:
        self._evenement_ou_404(evenement_id)
        return self._invitations.list_invites_of_event(
            evenement_id, statut=statut, limit=limit, offset=offset
        )

    def importer(self, evenement_id: int, request: ImportInvitesRequest) -> ImportInvitesResponse:
        self._evenement_ou_404(evenement_id)
        lignes = lire_invites_csv(request.csv)
        if not request.confirmer:
            return self._traiter_import(evenement_id, lignes, confirmer=False, selection=None)
        with self.transaction():
            self._invitations.verrouiller_evenement(evenement_id)
            return self._traiter_import(
                evenement_id, lignes, confirmer=True,
                selection=set(request.lignes) if request.lignes is not None else None,
            )

    def _traiter_import(
        self, evenement_id: int, lignes: list[tuple[LigneImportInvite, InviteCreate | None]],
        *, confirmer: bool, selection: set[int] | None,
    ) -> ImportInvitesResponse:
        # La confirmation refait la résolution et le calcul des places sous le verrou de l'événement.
        capacite = self._salles.capacite_evenement(evenement_id)
        occupees = places_occupees(self._invitations.compter_par_statut(evenement_id))
        par_email: dict[str, list[Invite]] = defaultdict(list)
        emails = {invite.email.lower() for _, invite in lignes if invite and invite.email}
        for invite in self._invites.get_by_emails(emails):
            if invite.email:
                par_email[invite.email.strip().lower()].append(invite)
        deja_associes = self._invitations.ids_deja_associes(
            evenement_id, {invite.id for invites in par_email.values() for invite in invites}
        )
        vus = set()
        candidats = []
        for ligne, invite in lignes:
            if invite is None:
                continue
            email = invite.email.lower() if invite.email else None
            # Sans e-mail, on ne fusionne pas avec le répertoire sur la base du nom.
            cle = ("email", email) if email else ("contact", invite.nom.casefold(), invite.telephone)
            correspondances = par_email.get(email, []) if email else []
            if cle in vus:
                ligne.statut, ligne.message = "IGNORE", "Doublon dans le fichier"
                continue
            vus.add(cle)
            if len(correspondances) > 1:
                ligne.statut, ligne.message = "IGNORE", "Plusieurs invités du répertoire ont cette adresse"
                continue
            existant = correspondances[0] if correspondances else None
            if existant is not None:
                if existant.id in deja_associes:
                    ligne.statut, ligne.message = "IGNORE", "Déjà associé à cet événement"
                    continue
                ligne.statut, ligne.message = "REUTILISE", f"Contact du répertoire conservé : {existant.nom}"
            if selection is None or ligne.ligne in selection:
                candidats.append((invite, existant))

        if confirmer and candidats:
            verifier_capacite(capacite, occupees, supplementaires=len(candidats))
            for invite, existant in candidats:
                contact = existant if existant is not None else self._invites.add(**invite.model_dump())
                self._invitations.add(contact.id, evenement_id)
        importes = len(candidats) if confirmer else 0
        return ImportInvitesResponse(
            lignes=[ligne for ligne, _ in lignes], importes=importes,
            places_restantes=None if capacite.total is None else max(0, capacite.total - occupees - importes),
        )

    def evenements_de_invite(
        self, invite_id: int, *, statut: StatutInvitation | None, limit: int, offset: int
    ) -> tuple[list[tuple[Any, Any]], int]:
        self._invite_ou_404(invite_id)
        invitations, total = self._invitations.list_for_invite(
            invite_id, statut=statut, limit=limit, offset=offset
        )
        # On libère la connexion avant d'appeler le service Événements (un appel par événement distinct).
        self._session.commit()
        cache: dict[int, Any] = {}
        lignes: list[tuple[Any, Any]] = []
        for invitation in invitations:
            if invitation.evenement_id not in cache:
                cache[invitation.evenement_id] = self._evenements.get(invitation.evenement_id)
            evenement = cache[invitation.evenement_id]
            if evenement is None:
                logger.warning(
                    "Événement %s référencé par l'invitation %s absent du service Événements : ignoré.",
                    invitation.evenement_id,
                    invitation.id,
                )
                continue
            lignes.append((evenement, invitation))
        return lignes, total

    def dissocier(self, evenement_id: int, invite_id: int) -> None:
        """Supprime l'association, sauf si l'invitation a déjà été envoyée ou a reçu une réponse."""
        self._evenement_ou_404(evenement_id)
        invitation = self._invitations.get_by_invite_and_event(invite_id, evenement_id)
        if invitation is None:
            raise NotFoundError(
                "ASSOCIATION_INTROUVABLE",
                f"L'invité {invite_id} n'est pas associé à l'événement {evenement_id}.",
            )
        if invitation.date_envoi is not None or invitation.statut != StatutInvitation.EN_ATTENTE.value:
            raise ConflictError(
                "ASSOCIATION_NON_SUPPRIMABLE",
                "Cette invitation a déjà été envoyée ou a reçu une réponse : "
                "l'association est conservée pour garder l'historique.",
            )
        # Le contrôle ci-dessus donne un message clair ; le DELETE conditionnel du dépôt garantit
        # qu'un envoi ou une réponse arrivé entre-temps n'est jamais effacé.
        with self.transaction():
            if not self._invitations.delete_if_pristine(invitation):
                raise ConflictError(
                    "ASSOCIATION_NON_SUPPRIMABLE",
                    "Cette invitation vient d'être envoyée ou de recevoir une réponse : "
                    "l'association est conservée pour garder l'historique.",
                )
