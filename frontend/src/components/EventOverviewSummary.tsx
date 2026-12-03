import { useEffect, useState } from 'react'
import { ArrowUpRight, Building2, ContactRound, Users, WalletCards } from 'lucide-react'
import budgetService, { isBudgetNotFound } from '../services/budgetService'
import inviteService from '../services/inviteService'
import prestataireService from '../services/prestataireService'
import reservationService from '../services/reservationService'

type Section = 'Salles' | 'Prestataires' | 'Invités' | 'Budget'
type Summary = { value: string; note: string; loading?: boolean }

const number = new Intl.NumberFormat('fr-FR', { maximumFractionDigits: 2 })
const amount = (value: number) => `${number.format(value)} MAD`
const loading: Summary = { value: '—', note: 'Chargement…', loading: true }
const unavailable: Summary = { value: '—', note: 'Données indisponibles' }
const cards = [
  { section: 'Salles', title: 'Salles réservées', icon: Building2, tone: 'blue' },
  { section: 'Prestataires', title: 'Contrats prestataires', icon: ContactRound, tone: 'violet' },
  { section: 'Invités', title: 'Places occupées', icon: Users, tone: 'teal' },
  { section: 'Budget', title: 'Solde du budget', icon: WalletCards, tone: 'indigo' },
] as const

export default function EventOverviewSummary({ eventId, onOpen }: { eventId: number; onOpen: (tab: Section) => void }) {
  const [summary, setSummary] = useState<Partial<Record<Section, Summary>>>({})

  useEffect(() => {
    let active = true
    const read = (section: Section, get: () => Promise<Summary>) => {
      void get()
        .catch(() => unavailable)
        .then(value => { if (active) setSummary(current => ({ ...current, [section]: value })) })
    }

    read('Salles', async () => {
      const rows = await reservationService.getByEvenement(eventId)
      const count = new Set(rows.filter(room => room.statut !== 'ANNULEE' && room.budgetApproved === true)
        .map(room => room.salleId)).size
      return { value: number.format(count), note: 'Salles avec réservation approuvée' }
    })
    read('Prestataires', async () => {
      const contracts = await prestataireService.listContractsByEvent(eventId)
      return { value: number.format(contracts.filter(contract => contract.statut !== 'ANNULE').length), note: 'Hors contrats annulés' }
    })
    read('Invités', async () => {
      const stats = await inviteService.getStatistics(eventId)
      return {
        value: number.format(stats.places_occupees),
        note: stats.capacite == null ? 'Capacité non renseignée' : `Sur ${number.format(stats.capacite)} places`,
      }
    })
    read('Budget', async () => {
      let budget
      try {
        budget = await budgetService.getByEventId(eventId)
      } catch (error) {
        if (isBudgetNotFound(error)) return { value: '—', note: 'Aucun budget créé' }
        throw error
      }
      const report = await budgetService.getReport(budget.id)
      return { value: amount(report.soldeRestant), note: `Sur ${amount(report.montantTotal)} alloués` }
    })

    return () => { active = false }
  }, [eventId])

  return <section className="event-overview-summary" aria-label="Chiffres clés de l’événement">
    {cards.map(({ section, title, icon: Icon, tone }) => {
      const content = summary[section] ?? loading
      return <button className={`event-summary-card ${tone}`} key={section} type="button"
        onClick={() => onOpen(section)} aria-busy={content.loading || undefined}>
        <span className="event-summary-top">
          <span className="event-summary-icon"><Icon size={18} aria-hidden="true" /></span>
          <span className="event-summary-label">{title}</span>
        </span>
        <span className="event-summary-value"><strong>{content.value}</strong><ArrowUpRight size={15} aria-hidden="true" /></span>
        <span className="event-summary-note">{content.note}</span>
      </button>
    })}
  </section>
}
