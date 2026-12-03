import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react'
import { CalendarDays, Check, ChevronDown, ChevronLeft, ChevronRight, Search } from 'lucide-react'
import evenementService, { getEvenementErrorMessage } from '../services/evenementService'
import type { Evenement, EvenementPage } from '../types/evenement'
import './event-picker.css'

const eventDate = new Intl.DateTimeFormat('fr-FR', { dateStyle: 'medium' })

export default function EventPicker({ selectedId, selectedTitle, onPick }: {
  selectedId?: number
  selectedTitle?: string
  onPick: (event: Evenement) => void
}) {
  const id = useId()
  const input = useRef<HTMLInputElement>(null)
  const control = useRef<HTMLDivElement>(null)
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const [attempt, setAttempt] = useState(0)
  const [result, setResult] = useState<EvenementPage | null>(null)
  const [error, setError] = useState('')
  const [active, setActive] = useState(-1)
  const rows = result?.page === page ? result.content : []
  const loading = !error && (!result || result.page !== page)
  const activeId = rows[active] ? `${id}-option-${rows[active].id}` : undefined

  useEffect(() => {
    if (!open) return
    const request = new AbortController()
    const timer = window.setTimeout(() => {
      void evenementService.list({ q: query.trim() || undefined, page, size: 10, sort: 'id,asc' }, request.signal)
        .then(response => { if (!request.signal.aborted) setResult(response) })
        .catch(reason => { if (!request.signal.aborted) setError(getEvenementErrorMessage(reason)) })
    }, query ? 250 : 0)
    return () => { window.clearTimeout(timer); request.abort() }
  }, [open, query, page, attempt])

  useEffect(() => {
    if (!open) return
    const outside = (event: PointerEvent) => {
      if (!control.current?.contains(event.target as Node)) setOpen(false)
    }
    document.addEventListener('pointerdown', outside)
    return () => document.removeEventListener('pointerdown', outside)
  }, [open])

  useEffect(() => {
    if (activeId) document.getElementById(activeId)?.scrollIntoView({ block: 'nearest' })
  }, [activeId])

  useEffect(() => {
    if (!open && document.activeElement === input.current) input.current?.select()
  }, [open, selectedTitle])

  function show() {
    setQuery('')
    setPage(0)
    setResult(null)
    setError('')
    setActive(-1)
    setOpen(true)
  }

  function select(event: Evenement) {
    onPick(event)
    input.current?.focus()
    setOpen(false)
  }

  function navigate(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault()
      if (!open) { show(); return }
      if (rows.length) setActive(current => event.key === 'ArrowDown'
        ? (current + 1) % rows.length
        : current <= 0 ? rows.length - 1 : current - 1)
    } else if (event.key === 'Enter') {
      event.preventDefault()
      if (!open) show()
      else if (rows[active]) select(rows[active])
    }
  }

  return <div className="event-picker-control" ref={control}
    onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget)) setOpen(false) }}
    onKeyDown={event => { if (open && event.key === 'Escape') { event.preventDefault(); input.current?.focus(); setOpen(false) } }}>
    <label htmlFor={id}>Événement sélectionné</label>
    <div className="event-picker-input">
      <Search size={16} aria-hidden="true" />
      <input id={id} ref={input} role="combobox" autoComplete="off" aria-autocomplete="list"
        aria-expanded={open} aria-controls={open ? `${id}-list` : undefined}
        aria-activedescendant={open ? activeId : undefined}
        value={open ? query : selectedTitle ?? ''} placeholder="Rechercher par titre ou lieu…"
        onFocus={() => { if (!open) show() }} onClick={() => { if (!open) show() }} onKeyDown={navigate}
        onChange={event => { setQuery(event.target.value); setPage(0); setActive(-1); setResult(null); setError(''); setOpen(true) }} />
      <button type="button" tabIndex={-1} aria-label={open ? 'Fermer la liste' : 'Ouvrir la liste'}
        onMouseDown={event => event.preventDefault()} onClick={() => {
          if (open) setOpen(false)
          else { input.current?.focus(); show() }
        }}><ChevronDown size={16} aria-hidden="true" /></button>
    </div>
    {open && <div className="event-picker-popover">
      {loading && <p className="event-picker-feedback" role="status">Recherche en cours…</p>}
      {error && <div className="event-picker-feedback">
        <p role="alert">{error}</p>
        <button type="button" className="btn btn-secondary" onClick={() => {
          input.current?.focus(); setError(''); setAttempt(value => value + 1)
        }}>Réessayer</button>
      </div>}
      <ul id={`${id}-list`} role="listbox" aria-label="Événements trouvés" aria-busy={loading} className="event-picker-results" hidden={!rows.length}>
        {rows.map((event, index) => <li id={`${id}-option-${event.id}`} key={event.id} role="option" aria-selected={event.id === selectedId}
          className={index === active ? 'is-active' : undefined} onMouseDown={e => e.preventDefault()} onClick={() => select(event)}>
          <span className="event-picker-result-icon"><CalendarDays size={17} aria-hidden="true" /></span>
          <span><strong>{event.titre}</strong><small>#{event.id} · {eventDate.format(new Date(event.dateDebut))}{event.lieu && ` · ${event.lieu}`}</small></span>
          {event.id === selectedId && <Check size={16} aria-hidden="true" />}
        </li>)}
      </ul>
      {!loading && !error && !rows.length && <p className="event-picker-feedback" role="status">Aucun événement trouvé.</p>}
      {result && result.totalPages > 1 && <div className="event-picker-pages">
        <button type="button" className="btn btn-secondary" disabled={loading || page === 0} onClick={() => { input.current?.focus(); setActive(-1); setPage(page - 1) }}><ChevronLeft size={14} /> Précédent</button>
        <span>Page {page + 1} sur {result.totalPages}</span>
        <button type="button" className="btn btn-secondary" disabled={loading || page + 1 >= result.totalPages} onClick={() => { input.current?.focus(); setActive(-1); setPage(page + 1) }}>Suivant <ChevronRight size={14} /></button>
      </div>}
    </div>}
  </div>
}
