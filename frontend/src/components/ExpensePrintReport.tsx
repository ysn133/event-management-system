import type { Budget, Depense, DepenseFilters, DepenseStatut } from '../types/budget'
import './expense-print-report.css'

const currency = new Intl.NumberFormat('fr-MA', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const calendarDate = new Intl.DateTimeFormat('fr-FR', { dateStyle: 'medium' })
const expenseDate = new Intl.DateTimeFormat('fr-FR', { day: '2-digit', month: '2-digit', year: 'numeric', timeZone: 'UTC' })
const date = (value: string) => expenseDate.format(new Date(value))
const amount = (value: number) => `${currency.format(value)} MAD`
const labels: Record<DepenseStatut, string> = {
  PREVUE: 'Prévue', EN_ATTENTE: 'En attente', PAYEE: 'Payée', ANNULEE: 'Annulée',
}

export default function ExpensePrintReport({ event, budget, rows, filters, search }: {
  event: { id: number; title: string; date: string }
  budget: Budget
  rows: Depense[]
  filters: DepenseFilters
  search: string
}) {
  const applied = [
    search.trim() && `Description : « ${search.trim()} »`,
    filters.categorie && `Catégorie : ${filters.categorie}`,
    filters.statut && `Statut : ${labels[filters.statut]}`,
    filters.dateDebut && `À partir du ${date(filters.dateDebut)}`,
    filters.dateFin && `Jusqu’au ${date(filters.dateFin)}`,
    filters.montantMin != null && `Minimum : ${amount(filters.montantMin)}`,
    filters.montantMax != null && `Maximum : ${amount(filters.montantMax)}`,
  ].filter(Boolean)
  const total = (include: (expense: Depense) => boolean) => rows.reduce((sum, row) => include(row) ? sum + row.montant : sum, 0)
  const figures = [
    ['Budget alloué à l’événement', amount(budget.montantTotal)],
    ['Total hors annulations', amount(total(row => row.statut !== 'ANNULEE'))],
    ['Montant payé', amount(total(row => row.statut === 'PAYEE'))],
    ['Montant en attente', amount(total(row => row.statut === 'EN_ATTENTE'))],
  ]

  return <article className="expense-print-report" aria-label="Rapport des dépenses">
    <div className="expense-print-heading">
      <div className="expense-print-brand"><strong>EventFlow</strong><span>FINANCES</span></div>
      <h1>Rapport des dépenses</h1>
      <p className="expense-print-event">{event.title}</p>
      <p className="expense-print-reference">Événement n° {event.id} · {calendarDate.format(new Date(event.date))} · Budget n° {budget.id}</p>
      <p className="expense-print-reference">Édité le {calendarDate.format(new Date())}</p>
    </div>
    <dl className="expense-print-totals">
      {figures.map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}
    </dl>
    <div className="expense-print-scope">
      <p><strong>Périmètre :</strong> {rows.length} {rows.length === 1 ? 'dépense' : 'dépenses'} · {applied.length ? applied.join(' · ') : 'Aucun filtre'}</p>
      <p>Les totaux des dépenses portent uniquement sur les lignes de ce rapport.</p>
    </div>
    {rows.length ? <table>
      <colgroup><col className="expense-print-date" /><col /><col className="expense-print-category" /><col className="expense-print-status" /><col className="expense-print-amount" /></colgroup>
      <thead><tr><th scope="col">Date</th><th scope="col">Description</th><th scope="col">Catégorie</th><th scope="col">Statut</th><th scope="col">Montant (MAD)</th></tr></thead>
      <tbody>{rows.map(row => <tr key={row.id}>
        <td>{date(row.dateDepense)}</td><td>{row.description}
          {row.sourceCancelled && <small>Source annulée · coût payé conservé</small>}
          {row.sourceMissing && <small>Source absente · à vérifier</small>}
        </td><td>{row.categorie}</td><td>{labels[row.statut]}</td><td>{currency.format(row.montant)}</td>
      </tr>)}</tbody>
    </table> : <p className="expense-print-empty">Aucune dépense à afficher pour ce périmètre.</p>}
  </article>
}
