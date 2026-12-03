import { useState } from 'react'
import { CalendarDays } from 'lucide-react'
import EventGuestsTab from '../components/EventGuestsTab'
import EventPicker from '../components/EventPicker'
import { EmptyAction, PageIntro } from '../components/ui'
import InvitesPage from './InvitesPage'

type EventChoice = { id: number; title: string }

export default function GuestsWorkspace({ events, loading, loadError, directory, flash, go }: {
  events: EventChoice[]
  loading: boolean
  loadError: string
  directory: boolean
  flash: (message: string) => void
  go: (path: string) => void
}) {
  const [selected, setSelected] = useState<EventChoice | null>(null)
  const event = selected ?? events[0]

  return <>
    <PageIntro eyebrow="Participants" title="Invités" text="Gérez les invités de chaque événement et suivez leurs réponses." />
    <nav className="tabs provider-tabs" aria-label="Rubriques des invités">
      {([['/invites', 'Par événement'], ['/invites/repertoire', 'Répertoire']] as const).map(([href, label]) => {
        const active = directory === (href === '/invites/repertoire')
        return <a key={href} href={href} className={active ? 'active' : undefined} aria-current={active ? 'page' : undefined}
          onClick={click => {
            if (click.button !== 0 || click.metaKey || click.ctrlKey || click.shiftKey || click.altKey) return
            click.preventDefault()
            if (!active) go(href)
          }}>{label}</a>
      })}
    </nav>
    {directory ? <InvitesPage go={go} flash={flash} /> : <>
      <EventPicker selectedId={event?.id} selectedTitle={event?.title}
        onPick={picked => setSelected({ id: picked.id, title: picked.titre })} />
      {event ? <EventGuestsTab key={event.id} event={event} go={go} flash={flash} />
        : loading ? <p className="description" role="status">Chargement des événements…</p>
        : loadError ? <p className="warning" role="alert">{loadError}</p>
        : <section className="card"><EmptyAction icon={CalendarDays} title="Aucun événement"
          text="Créez un événement pour y associer des invités." action="Créer un événement" onClick={() => go('/evenements')} /></section>}
    </>}
  </>
}
