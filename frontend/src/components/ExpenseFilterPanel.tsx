import { useId, useState, type FormEvent, type ReactNode } from 'react'
import { ChevronDown, SlidersHorizontal } from 'lucide-react'
import type { DepenseFilters, DepenseStatut } from '../types/budget'
import './expense-filter-panel.css'

type Props = {
  id?: string
  hidden?: boolean
  value: DepenseFilters
  statuses: { value: DepenseStatut; label: string }[]
  search?: ReactNode
  onApply: (filters: DepenseFilters) => void
  onReset: () => void
}

export default function ExpenseFilterPanel({ id, hidden, value, statuses, search, onApply, onReset }: Props) {
  const [draft, setDraft] = useState(value)
  const [error, setError] = useState('')
  const [expanded, setExpanded] = useState(false)
  const advancedId = useId()
  const change = <K extends keyof DepenseFilters,>(key: K, next: DepenseFilters[K]) => {
    setDraft(current => ({ ...current, [key]: next }))
    setError('')
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (draft.dateDebut && draft.dateFin && draft.dateDebut > draft.dateFin) {
      setExpanded(true)
      setError('La date « Jusqu’au » doit être égale ou postérieure à la date « À partir du ».')
      return
    }
    if (draft.montantMin != null && draft.montantMax != null && draft.montantMin > draft.montantMax) {
      setExpanded(true)
      setError('Le montant maximal doit être supérieur ou égal au montant minimal.')
      return
    }
    onApply({ ...draft, categorie: draft.categorie?.trim() || undefined })
  }

  const advancedCount = [value.dateDebut, value.dateFin, value.montantMin, value.montantMax].filter(filter => filter != null).length

  return <form id={id} hidden={hidden} className="expense-filter-panel" aria-label="Filtres des dépenses" onSubmit={submit}>
    <div className="expense-filter-toolbar">
      {search}
      <label>Catégorie<input value={draft.categorie ?? ''} placeholder="Toutes les catégories" onChange={e => change('categorie', e.target.value)} /></label>
      <label>Statut<select value={draft.statut ?? ''} onChange={e => change('statut', (e.target.value || undefined) as DepenseStatut | undefined)}>
        <option value="">Tous les statuts</option>
        {statuses.map(status => <option key={status.value} value={status.value}>{status.label}</option>)}
      </select></label>
      <button type="button" className="btn btn-secondary expense-filter-toggle" aria-expanded={expanded} aria-controls={advancedId} onClick={() => setExpanded(open => !open)}>
        <SlidersHorizontal size={15} aria-hidden="true" />
        Plus de filtres
        {advancedCount > 0 && <span className="expense-filter-count">{advancedCount}</span>}
        <ChevronDown size={14} aria-hidden="true" />
      </button>
      <div className="expense-filter-actions">
        <button type="button" className="btn btn-secondary" onClick={() => { setDraft({}); setError(''); onReset() }}>Réinitialiser</button>
        <button type="submit" className="btn btn-primary">Appliquer</button>
      </div>
    </div>
    <div id={advancedId} hidden={!expanded} className="expense-filter-groups">
      <fieldset>
        <legend>Date de la dépense</legend>
        <div className="expense-filter-fields">
          <label>À partir du<input type="date" value={draft.dateDebut ?? ''} onChange={e => change('dateDebut', e.target.value || undefined)} /></label>
          <label>Jusqu’au<input type="date" value={draft.dateFin ?? ''} onChange={e => change('dateFin', e.target.value || undefined)} /></label>
        </div>
        <p>Dates incluses. Vous pouvez ne renseigner qu’une seule date.</p>
      </fieldset>
      <fieldset>
        <legend>Montant (MAD)</legend>
        <div className="expense-filter-fields">
          <label>Minimum<input type="number" min="0" step="0.01" placeholder="Sans minimum" value={draft.montantMin ?? ''} onChange={e => change('montantMin', e.target.value === '' ? undefined : e.target.valueAsNumber)} /></label>
          <label>Maximum<input type="number" min="0" step="0.01" placeholder="Sans maximum" value={draft.montantMax ?? ''} onChange={e => change('montantMax', e.target.value === '' ? undefined : e.target.valueAsNumber)} /></label>
        </div>
      </fieldset>
    </div>
    {error && <p className="expense-filter-error" role="alert">{error}</p>}
  </form>
}
