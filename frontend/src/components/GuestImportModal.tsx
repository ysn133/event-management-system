import { useState } from 'react'
import { Download, Upload } from 'lucide-react'
import inviteService, { getInviteErrorMessage, type GuestImportPreview } from '../services/inviteService'
import { Badge, Button, Modal } from './ui'

const eligible = (row: GuestImportPreview['lignes'][number]) => row.statut === 'NOUVEAU' || row.statut === 'REUTILISE'

export default function GuestImportModal({ event, onClose, onImported }: {
  event: { id: number; title: string }
  onClose: () => void
  onImported: (imported: number, selected: number) => void
}) {
  const [file, setFile] = useState<File | null>(null)
  const [csv, setCsv] = useState('')
  const [preview, setPreview] = useState<GuestImportPreview | null>(null)
  const [selected, setSelected] = useState<Set<number>>(new Set())
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const ready = preview?.lignes.filter(eligible) ?? []
  const exceedsCapacity = preview?.places_restantes != null && selected.size > preview.places_restantes

  async function inspect() {
    if (!file || busy) return
    setError('')
    if (file.size > 256 * 1024) { setError('Le fichier ne doit pas dépasser 256 Ko.'); return }
    setBusy(true)
    try {
      let content: string
      try { content = new TextDecoder('utf-8', { fatal: true }).decode(await file.arrayBuffer()) }
      catch { setError('Enregistrez le fichier au format CSV UTF-8, puis réessayez.'); return }
      if (!content.trim()) { setError('Le fichier est vide.'); return }
      const result = await inviteService.importGuests(event.id, content)
      setCsv(content)
      setPreview(result)
      setSelected(new Set(result.lignes.filter(eligible).map(row => row.ligne)))
    } catch (reason) {
      setError(getInviteErrorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  async function confirm() {
    if (!selected.size || exceedsCapacity || busy) return
    setBusy(true)
    setError('')
    try {
      const result = await inviteService.importGuests(event.id, csv, [...selected])
      onImported(result.importes, selected.size)
    } catch (reason) {
      setError(getInviteErrorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  return <Modal wide title="Importer des invités" onClose={() => { if (!busy) onClose() }}>
    <div className="guest-import-body">
      <p>Ajoutez des invités à <strong>{event.title}</strong>. Aucune invitation ne sera envoyée.</p>
      <div className="guest-import-upload">
        <label>Fichier CSV
          <input type="file" accept=".csv,text/csv" disabled={busy} onChange={e => {
            setFile(e.target.files?.[0] ?? null); setPreview(null); setSelected(new Set()); setCsv(''); setError('')
          }} />
        </label>
        <a href={`${import.meta.env.BASE_URL}modele-invites.csv`} className="btn btn-secondary" download><Download size={15} /> Modèle CSV</a>
        <Button kind="secondary" disabled={!file || busy} onClick={() => void inspect()}>{busy && !preview ? 'Lecture…' : 'Prévisualiser'}</Button>
      </div>
      <p className="guest-import-hint">Depuis Excel, enregistrez en CSV UTF-8. Limite : 250 invités par fichier. Le nom et au moins un moyen de contact sont obligatoires.</p>
      {preview && <>
        <div className="guest-import-summary">
          <span><strong>{selected.size}</strong> sélectionné(s) · {preview.lignes.length - ready.length} ligne(s) non importable(s)
            {preview.places_restantes != null && ` · ${preview.places_restantes} place(s) disponible(s)`}</span>
          {ready.length > 0 && <Button kind="ghost" disabled={busy} onClick={() => setSelected(selected.size ? new Set() : new Set(ready.map(row => row.ligne)))}>
            {selected.size ? 'Tout désélectionner' : 'Tout sélectionner'}
          </Button>}
        </div>
        <div className="table-scroll guest-import-preview">
          <table aria-label="Prévisualisation de l’import"><thead><tr><th>Sélection</th><th>Ligne</th><th>Invité</th><th>Résultat</th></tr></thead>
            <tbody>{preview.lignes.map(row => <tr key={row.ligne}>
              <td>{eligible(row) && <input type="checkbox" aria-label={`Importer la ligne ${row.ligne} : ${row.nom}`}
                checked={selected.has(row.ligne)} disabled={busy}
                onChange={e => { const checked = e.target.checked; setSelected(current => {
                  const next = new Set(current)
                  if (checked) next.add(row.ligne); else next.delete(row.ligne)
                  return next
                }) }} />}</td>
              <td>{row.ligne}</td>
              <td><strong>{row.nom || '—'}</strong><small>{[row.email, row.telephone].filter(Boolean).join(' · ')}</small></td>
              <td><Badge tone={eligible(row) ? 'green' : row.statut === 'INVALIDE' ? 'orange' : 'gray'}>{row.message}</Badge></td>
            </tr>)}</tbody>
          </table>
        </div>
      </>}
      {exceedsCapacity && <p className="warning" role="status">La sélection dépasse les places disponibles. Désélectionnez des lignes pour continuer.</p>}
      {error && <p className="warning" role="alert">{error}</p>}
      <div className="form-actions">
        <Button kind="secondary" disabled={busy} onClick={onClose}>Annuler</Button>
        <Button disabled={busy || !selected.size || exceedsCapacity} onClick={() => void confirm()}><Upload size={15} />{busy && preview ? 'Traitement…' : 'Importer la sélection'}</Button>
      </div>
    </div>
  </Modal>
}
