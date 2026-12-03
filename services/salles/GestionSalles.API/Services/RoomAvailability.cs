using System.Text.Json;
using GestionSalles.API.Models;

namespace GestionSalles.API.Services;

/// <summary>The same occupancy rule drives catalogue availability and reservation writes.</summary>
internal static class RoomAvailability
{
    // No end means availability at the given instant, not across the entire catalogue history.
    internal static IQueryable<ReservationSalle> Candidates(
        IQueryable<ReservationSalle> reservations, DateTime start, DateTime? end)
    {
        if (end is DateTime stop)
            return reservations.Where(r => r.BudgetSyncState == "PENDING" ||
                (r.Statut != "ANNULEE" && r.BudgetApproved && r.DateDebut < stop && r.DateFin > start));

        return reservations.Where(r => r.BudgetSyncState == "PENDING" ||
            (r.Statut != "ANNULEE" && r.BudgetApproved && r.DateDebut <= start && r.DateFin > start));
    }

    internal static bool Blocks(ReservationSalle reservation, DateTime start, DateTime? end)
    {
        bool Overlaps(DateTime from, DateTime to) =>
            to > start && (end is DateTime stop ? from < stop : from <= start);

        if (reservation.Statut != "ANNULEE" && reservation.BudgetApproved &&
            Overlaps(reservation.DateDebut, reservation.DateFin)) return true;

        if (reservation.BudgetSyncState != "PENDING") return false;

        // Keep the old approved slot above and hold the proposed slot until Budget replies.
        // A proposed cancellation doesn't add a new occupied slot.
        try
        {
            var proposal = reservation.PendingPayload == null ? null : JsonSerializer.Deserialize<RoomChange>(reservation.PendingPayload);
            if (proposal == null || proposal.DateFin <= proposal.DateDebut) return true; // An unreadable hold must be resolved.
            return proposal.Statut != "ANNULEE" && Overlaps(proposal.DateDebut, proposal.DateFin);
        }
        catch (JsonException)
        {
            return true;
        }
    }
}
