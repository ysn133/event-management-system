import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { ArrowRight, CalendarDays, Check, ChevronDown, ChevronRight, CircleAlert, ClipboardList, DoorOpen, FileText, History, Info, ListChecks, LoaderCircle, Play, Plus, ReceiptText, RefreshCw, Sparkles, Trash2, Users, Wallet, type LucideIcon } from 'lucide-react'
import { Badge, Button, PageIntro } from '../components/ui'
import { plannerError, plannerService, type ManualExpense, type ModelProvider, type PlanDraft, type ProviderProposal, type SavedPlan, type Summary } from '../services/plannerService'
import { prefillDraftPrices, proposedPrice } from './plannerReview'
import './planner.css'

const providerNames = { deepseek: 'DeepSeek', openai: 'OpenAI' }
const states = { DRAFT: 'Brouillon', APPROVED: 'Approuvé', RUNNING: 'En cours', BLOCKED: 'Étape refusée', REVIEW_REQUIRED: 'À vérifier', COMPLETED: 'Terminé', REJECTED: 'Rejeté' }
const stepNames = { EVENT: 'Créer l’événement', BUDGET: 'Créer le budget', ROOM: 'Réserver la salle', PROVIDER: 'Assigner le prestataire', EXPENSE: 'Créer la dépense prévue' }
const numberFormat = new Intl.NumberFormat('fr-FR')
const dateFormat = new Intl.DateTimeFormat('fr-FR', { dateStyle: 'medium', timeZone: 'Africa/Casablanca' })
const money = (amount: number) => numberFormat.format(amount) + ' MAD'
const dateLabel = (value: string | null) => value && Number.isFinite(Date.parse(value)) ? dateFormat.format(new Date(value)) : null
const number = (value: string) => value === '' ? null : Number(value)
const utc = (value: string) => value ? new Date(value).toISOString() : null
const local = (value: string | null) => {
  if (!value) return ''
  const date = new Date(value)
  if (!Number.isFinite(date.getTime())) return ''
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16)
}
const blankProvider: ProviderProposal = { prestataireId: null, prestation: null, datePrestation: null, estimation: null, montant: null }

function ReviewSection({ icon: Icon, title, detail, initialOpen = false, children }: {
  icon: LucideIcon; title: string; detail?: string; initialOpen?: boolean; children: ReactNode
}) {
  return <details className="card planner-section" open={initialOpen}>
    <summary>
      <span className="planner-symbol"><Icon size={18} aria-hidden="true" /></span>
      <span className="planner-section-title"><strong>{title}</strong>{detail && <small>{detail}</small>}</span>
      <ChevronDown className="planner-section-chevron" size={18} aria-hidden="true" />
    </summary>
    <div className="planner-section-content">{children}</div>
  </details>
}

export default function PlannerPage({ go }: { go: (path: string) => void }) {
  const [brief, setBrief] = useState('')
  const [budgetMax, setBudgetMax] = useState<number | null>(null)
  const [providers, setProviders] = useState<ModelProvider[] | null>(null)
  const [provider, setProvider] = useState<ModelProvider>('deepseek')
  const [recent, setRecent] = useState<Summary[]>([])
  const [plan, setPlan] = useState<SavedPlan | null>(null)
  const [view, setView] = useState<'compose' | 'review'>('compose')
  const [draft, setDraft] = useState<PlanDraft | null>(null)
  const [busy, setBusy] = useState('')
  const [error, setError] = useState('')
  const [reviewMessage, setReviewMessage] = useState('')
  const active = useRef(false)
  const reviewTitle = useRef<HTMLHeadingElement>(null)
  const planId = plan?.id

  useEffect(() => {
    active.current = true
    Promise.all([plannerService.config(), plannerService.recent()]).then(([config, items]) => {
      if (!active.current) return
      setProviders(config.providers); setProvider(config.providers[0] ?? 'deepseek'); setRecent(items)
    }).catch(reason => { if (active.current) setError(plannerError(reason)) })
    return () => { active.current = false }
  }, [])

  useEffect(() => {
    if (!planId) return
    window.scrollTo({ top: 0, behavior: 'auto' })
    if (view === 'review') reviewTitle.current?.focus({ preventScroll: true })
  }, [view, planId])

  function show(next: SavedPlan, prefill = false) {
    if (!active.current) return
    setView('review')
    setPlan(next); setDraft(prefill ? prefillDraftPrices(next) : next.draft)
    setRecent(items => [{ id: next.id, revision: next.revision, titre: next.draft.titre, state: next.state },
      ...items.filter(item => item.id !== next.id)].slice(0, 15))
  }

  async function perform(label: string, work: () => Promise<SavedPlan>, prefill = false) {
    setBusy(label); setError(''); setReviewMessage('')
    try { show(await work(), prefill) }
    catch (reason) { if (active.current) setError(plannerError(reason)) }
    finally { if (active.current) setBusy('') }
  }

  async function approve() {
    if (!plan || !draft || busy) return
    setBusy('Approbation…'); setError(''); setReviewMessage('')
    try {
      const reviewed = dirty ? await plannerService.save(plan, draft) : plan
      show(reviewed)
      if (reviewed.state === 'COMPLETED') return
      if (reviewed.issues.length) {
        setReviewMessage('Corrigez les points signalés ci-dessous, puis approuvez à nouveau.')
        return
      }
      show(await plannerService.act(reviewed, 'approve'))
      setReviewMessage('Plan approuvé. Aucun engagement n’a été créé par cette action. Vous pouvez lancer l’exécution.')
    } catch (reason) {
      if (active.current) setReviewMessage(plannerError(reason))
    } finally {
      if (active.current) setBusy('')
    }
  }

  async function run() {
    if (!plan || busy || plan.state !== 'APPROVED') return
    let current = plan
    setBusy('Exécution en cours…'); setError(''); setReviewMessage('')
    try {
      while (active.current && current.state === 'APPROVED') {
        current = await plannerService.act(current, 'run')
        show(current)
      }
    } catch (reason) {
      if (active.current) setReviewMessage(plannerError(reason))
    } finally {
      if (active.current) setBusy('')
    }
  }

  const update = <K extends keyof PlanDraft,>(key: K, value: PlanDraft[K]) =>
    setDraft(current => current && ({ ...current, [key]: value }))
  const changeProvider = (index: number, delta: Partial<ProviderProposal>) =>
    setDraft(current => current && ({ ...current, prestataires: current.prestataires.map((p, i) => i === index ? { ...p, ...delta } : p) }))
  const changeManualExpense = (index: number, delta: Partial<ManualExpense>) =>
    setDraft(current => current && ({ ...current, fraisAnnexes: (current.fraisAnnexes ?? []).map((expense, i) => i === index ? { ...expense, ...delta } : expense) }))
  const generate = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!busy && providers?.includes(provider)) void perform('Génération du plan…', () => plannerService.generate(brief.trim(), provider, budgetMax), true)
  }
  const editable = Boolean(plan && ['DRAFT', 'APPROVED', 'BLOCKED'].includes(plan.state))
  const dirty = Boolean(plan && JSON.stringify(plan.draft) !== JSON.stringify(draft))
  const receipts = plan?.steps.filter(step => step.resourceId != null) ?? []
  const eventId = receipts.find(step => step.kind === 'EVENT')?.resourceId
  const budgetDone = receipts.some(step => step.kind === 'BUDGET')
  const roomDone = receipts.some(step => step.kind === 'ROOM')
  const providerDone = receipts.filter(step => step.kind === 'PROVIDER').length
  const expenseDone = receipts.filter(step => step.kind === 'EXPENSE').length
  const canRetryExpense = plan?.state === 'REVIEW_REQUIRED' && plan.steps.find(step => step.resourceId == null)?.kind === 'EXPENSE'
  const canApprove = editable && (plan?.state !== 'APPROVED' || dirty)
  const roomCost = draft?.roomRequested ? draft.prixSalle ?? 0 : 0
  const providerCost = (draft?.prestataires.reduce((sum, p) => sum + Math.round((p.montant ?? 0) * 100), 0) ?? 0) / 100
  const proposedTotal = (Math.round(roomCost * 100) + Math.round(providerCost * 100)) / 100
  const manualExpenses = draft?.fraisAnnexes ?? []
  const manualTotalCents = manualExpenses.reduce((sum, row) => sum + Math.round((row.estimation ?? 0) * 100), 0)
  const projectedCents = Math.round(proposedTotal * 100) + manualTotalCents
  const overBy = draft?.montantTotal != null && !draft.depassementAutorise
    ? (projectedCents - Math.round(draft.montantTotal * 100)) / 100 : 0
  const budgetCents = draft?.montantTotal == null ? null : Math.round(draft.montantTotal * 100)
  const remainingCents = budgetCents == null ? null : budgetCents - projectedCents
  const budgetPercent = budgetCents != null && budgetCents > 0 ? Math.round(projectedCents / budgetCents * 100) : null
  const nextStepIndex = plan?.steps.findIndex(step => step.resourceId == null)
  const roomName = plan?.catalogue.salles.find(room => room.id === draft?.salleId)?.nom
  const reviewing = view === 'review' && plan != null && draft != null

  return <div className="planner-page">
    <div className="planner-heading">
      <PageIntro eyebrow="Organisation" title="Assistant IA" text="Décrivez votre événement, puis vérifiez le plan avant de le lancer." />
      {plan && (reviewing
        ? <Button kind="secondary" disabled={Boolean(busy)} onClick={() => setView('compose')}><Plus size={16} />Nouveau plan</Button>
        : <Button kind="secondary" disabled={Boolean(busy)} onClick={() => setView('review')}>Reprendre le plan<ArrowRight size={16} /></Button>)}
    </div>
    {busy && <div className="planner-live" role="status"><LoaderCircle className="planner-spinner" aria-hidden="true" size={16} />{busy}</div>}
    {error && <p className="warning planner-warning" role="alert">{error}</p>}
    <div className="planner-layout">
      <div className="planner-main">
      {!reviewing && <section className="card planner-composer" aria-labelledby="planner-compose-title">
        <div className="planner-composer-intro">
          <span className="planner-symbol planner-symbol-hero"><Sparkles size={22} aria-hidden="true" /></span>
          <div><h3 id="planner-compose-title">Décrivez votre événement</h3><p>Écrivez comme vous le diriez à un collègue. L’assistant prépare une proposition de salle, de prestations et de budget.</p></div>
        </div>
        <form className="planner-form" onSubmit={generate}>
          <div className="planner-brief">
            <label htmlFor="planner-brief">Votre brief</label>
            <textarea id="planner-brief" value={brief} onChange={e => setBrief(e.target.value)} maxLength={2400}
              required disabled={Boolean(busy)} placeholder="On organise une journée de recrutement pour 180 personnes. Il nous faut une salle, un buffet, des micros et des badges d’accueil…" />
            <div className="planner-brief-meta"><span>Précisez la date, l’effectif et ce dont vous avez besoin.</span><span>{brief.length}/2 400</span></div>
          </div>
          <div className="planner-form-options">
            <label>Budget maximum (MAD)<input type="number" min="0.01" step="0.01" placeholder="Aucun plafond"
              value={budgetMax ?? ''} disabled={Boolean(busy)} onChange={e => setBudgetMax(number(e.target.value))}
              aria-describedby="planner-budget-help" />
              <small id="planner-budget-help">Facultatif · Ce plafond prime sur celui du brief.</small>
            </label>
            <label>Fournisseur IA<select disabled={!providers?.length || Boolean(busy)} value={provider} onChange={e => setProvider(e.target.value as ModelProvider)}>
              {providers?.length ? providers.map(option => <option key={option} value={option}>{providerNames[option]}</option>)
                : <option value={provider}>{providers === null ? 'Chargement…' : 'Non configuré'}</option>}
            </select></label>
          </div>
          {providers?.length === 0 && <p className="warning planner-warning">Configurez une clé DeepSeek ou OpenAI sur le serveur Événements.</p>}
          <div className="planner-compose-footer">
            <p><Info size={15} aria-hidden="true" />Le brief et une sélection du catalogue sont envoyés au fournisseur IA. N’y mettez pas de données personnelles ni de secrets.</p>
            <Button type="submit" disabled={!brief.trim() || !providers?.length || Boolean(busy)}>
              <Sparkles size={16} aria-hidden="true" />Générer le plan
            </Button>
          </div>
        </form>
      </section>}
      {reviewing && <section className="planner-review" aria-label="Révision du plan">
        <div className="card planner-review-bar">
          <div className="planner-review-heading">
            <p className="eyebrow">Plan d’événement</p>
            <h3 ref={reviewTitle} tabIndex={-1}>{draft.titre || 'Plan à compléter'}</h3>
            <div className="planner-status"><Badge tone={plan.state === 'COMPLETED' || plan.state === 'APPROVED' && !dirty ? 'green' : plan.problem ? 'orange' : 'blue'}>
              {dirty ? 'Modifications non approuvées' : states[plan.state]}
            </Badge><span>{providerNames[plan.provider]} · Révision {plan.revision}</span></div>
          </div>
          <dl className="planner-metrics">
            <div><dt>Budget du plan</dt><dd>{budgetCents != null ? money(budgetCents / 100) : 'À confirmer'}</dd></div>
            <div><dt>Total prévisionnel</dt><dd>{money(projectedCents / 100)}</dd></div>
            <div><dt>{remainingCents != null && remainingCents < 0 ? 'Dépassement' : 'Marge restante'}</dt>
              <dd className={remainingCents != null && remainingCents < 0 ? 'is-over' : 'is-remaining'}>{remainingCents == null ? '—' : money(Math.abs(remainingCents) / 100)}</dd></div>
          </dl>
          {budgetPercent != null && <div className="planner-budget-meter">
            <meter aria-label="Part du budget prévue" min={0} max={100} value={Math.min(100, Math.max(0, budgetPercent))}
              className={budgetPercent > 100 ? 'is-over' : undefined} /><span>{budgetPercent} % du budget</span>
          </div>}
          {manualExpenses.length > 0 && <p className="planner-note planner-manual-summary">
            <ReceiptText size={16} aria-hidden="true" /><span>{draft.expenseExecutionEnabled
              ? <><strong>Dépenses prévues : {expenseDone}/{manualExpenses.length} dans Budget</strong> · {money(manualTotalCents / 100)} inclus dans le total.</>
              : <><strong>{manualExpenses.length} frais à saisir séparément</strong> · {money(manualTotalCents / 100)} inclus dans le total.</>}
            {manualExpenses.some(row => row.estimation === null) && ' Certains montants restent à estimer.'}</span>
          </p>}
          <div className="planner-review-footer">
            {editable && <span className="planner-note">{receipts.length ? 'Les étapes terminées sont conservées.' : 'Aucune création avant l’exécution.'}</span>}
          <div className="planner-primary-action">
            {eventId && <Button kind="secondary" disabled={Boolean(busy)} onClick={() => go(`/evenements/${eventId}`)}>Ouvrir l’événement <ArrowRight size={15} /></Button>}
            {canApprove && <Button disabled={Boolean(busy)} onClick={() => void approve()}><Check size={15} />{dirty ? 'Enregistrer et approuver' : 'Approuver le plan'}</Button>}
            {plan.state === 'APPROVED' && !dirty && <Button disabled={Boolean(busy)} onClick={() => void run()}><Play size={15} />Exécuter le plan</Button>}
          </div>
          </div>
          {editable && overBy > 0 && <p className="warning planner-warning">Dépassement de {money(overBy)} : salle {money(roomCost)} + prestataires {money(providerCost)}{manualExpenses.length > 0 && <> + frais annexes {money(manualTotalCents / 100)}</>}.</p>}
          {reviewMessage && <p className="planner-review-feedback" role="status">{reviewMessage}</p>}
        </div>
        {plan.problem && <div className="warning planner-warning planner-notice" role="alert">
          <CircleAlert size={18} aria-hidden="true" /><div><strong>{nextStepIndex != null && nextStepIndex >= 0 ? stepNames[plan.steps[nextStepIndex].kind] : 'Exécution interrompue'}</strong><p>{plan.problem}</p></div>
        </div>}
        {plan.state === 'RUNNING' && <p className="planner-note">Cette étape est en cours ou son résultat n’a pas pu être enregistré. Actualisez le plan et vérifiez l’événement avant de relancer quoi que ce soit.</p>}
        {plan.state === 'REVIEW_REQUIRED' && (canRetryExpense
          ? <div className="planner-notes"><p className="planner-note">La réponse de Budget n’a pas été confirmée. La relance réutilise la même référence et ne créera pas de doublon.</p>
            <Button kind="secondary" disabled={Boolean(busy)} onClick={() => void perform('Relance de la dépense…', () => plannerService.act(plan, 'retry-expense'))}>Relancer la dépense</Button></div>
          : <p className="planner-note">La relance automatique est bloquée pour ne pas créer de doublon. Vérifiez l’étape dans le service indiqué.</p>)}
        {editable && !dirty && plan.issues.length > 0 && <div className="planner-notes planner-blockers planner-notice">
          <CircleAlert size={18} aria-hidden="true" /><div><strong>À corriger avant approbation</strong>
          <ul>{plan.issues.map(issue => <li key={issue}>{issue}</li>)}</ul></div></div>}
        <div className="planner-edit" key={plan.id}>
          <ReviewSection icon={CalendarDays} title="Événement"
            detail={[dateLabel(draft.dateDebut), draft.lieu, draft.attendanceMax == null ? null : `${draft.attendanceMax} participants max.`].filter(Boolean).join(' · ') || 'Date et lieu à renseigner'}>
          <fieldset disabled={!editable || Boolean(busy) || Boolean(eventId)}>
            <div className="planner-fields">
              <label>Titre<input value={draft.titre ?? ''} maxLength={200} onChange={e => update('titre', e.target.value)} /></label>
              <label>Lieu<input value={draft.lieu ?? ''} maxLength={255} onChange={e => update('lieu', e.target.value)} /></label>
              <label>Début<input type="datetime-local" value={local(draft.dateDebut)} onChange={e => update('dateDebut', utc(e.target.value))} /></label>
              <label>Fin<input type="datetime-local" value={local(draft.dateFin)} onChange={e => update('dateFin', utc(e.target.value))} /></label>
              <label>Participants, minimum<input type="number" min="1" value={draft.attendanceMin ?? ''} onChange={e => update('attendanceMin', number(e.target.value))} /></label>
              <label>Participants, maximum<input type="number" min="1" value={draft.attendanceMax ?? ''} onChange={e => update('attendanceMax', number(e.target.value))} /></label>
              <label className="planner-full">Description<textarea value={draft.description ?? ''} maxLength={2500} onChange={e => update('description', e.target.value)} /></label>
            </div>
          </fieldset>
          </ReviewSection>
          <ReviewSection icon={Wallet} title="Budget" detail={draft.montantTotal == null ? 'Montant à confirmer' : money(draft.montantTotal)}>
          <fieldset disabled={!editable || Boolean(busy) || budgetDone}>
            <div className="planner-fields">
              <label>Montant total (MAD)<input type="number" min="0.01" step="0.01" value={draft.montantTotal ?? ''} onChange={e => update('montantTotal', number(e.target.value))} /></label>
              <label className="planner-check"><input type="checkbox" checked={Boolean(draft.depassementAutorise)} onChange={e => update('depassementAutorise', e.target.checked)} />Autoriser le dépassement</label>
            </div>
          </fieldset>
          </ReviewSection>
          <ReviewSection icon={DoorOpen} title="Salle" detail={draft.roomRequested ? roomName ?? 'Salle à choisir' : 'Aucune réservation'}
            initialOpen={Boolean(plan.problem && nextStepIndex != null && nextStepIndex >= 0 && plan.steps[nextStepIndex].kind === 'ROOM')}>
          <fieldset disabled={!editable || Boolean(busy) || roomDone || providerDone > 0}>
            <label className="planner-check"><input type="checkbox" checked={Boolean(draft.roomRequested)} onChange={e => update('roomRequested', e.target.checked)} />Inclure une réservation</label>
            {draft.roomRequested && <div className="planner-fields">
              <label>Salle<select value={draft.salleId ?? ''} onChange={e => {
                const id = number(e.target.value)
                setDraft({ ...draft, salleId: id, prixSalle: plan.catalogue.salles.find(r => r.id === id)?.tarif ?? null })
              }}><option value="">Choisir une salle</option>{plan.catalogue.salles.map(room =>
                <option key={room.id} value={room.id}>{room.nom} · {room.capacite} places</option>)}</select></label>
              <label>Prix à réserver (MAD)<input type="number" min="0.01" step="0.01" value={draft.prixSalle ?? ''} onChange={e => update('prixSalle', number(e.target.value))} /></label>
              <p className="planner-note planner-full">Le créneau reprend les dates de l’événement. La disponibilité est vérifiée à la réservation.</p>
            </div>}
          </fieldset>
          </ReviewSection>
          <ReviewSection icon={Users} title="Prestataires" detail={`${draft.prestataires.length} contrat${draft.prestataires.length === 1 ? '' : 's'} · ${money(providerCost)}`}>
          <fieldset disabled={!editable || Boolean(busy)}>
            <p className="planner-note">Les prix sont préremplis à partir des estimations ou du tarif indicatif du catalogue. Vérifiez-les avant d’approuver.</p>
            {draft.prestataires.map((entry, index) => <fieldset key={index} className="planner-provider" disabled={index < providerDone}>
              <legend>Contrat {index + 1}</legend>
              <div className="planner-fields">
                <label>Prestataire<select value={entry.prestataireId ?? ''} onChange={e => changeProvider(index, { prestataireId: number(e.target.value) })}>
                  <option value="">Choisir un prestataire</option>{plan.catalogue.prestataires.map(p =>
                    <option key={p.id} value={p.id}>{p.nom} · {p.typeService} · tarif indicatif {money(p.tarif)}</option>)}</select></label>
                <label>Prestation<input value={entry.prestation ?? ''} maxLength={255} onChange={e => changeProvider(index, { prestation: e.target.value })} /></label>
                <label>Date de la prestation<input type="datetime-local" value={local(entry.datePrestation)} onChange={e => changeProvider(index, { datePrestation: utc(e.target.value) })} /></label>
                <label>Montant à approuver (MAD)<input type="number" min="0.01" step="0.01" value={entry.montant ?? ''} onChange={e => changeProvider(index, { montant: number(e.target.value) })} /></label>
                {entry.estimation != null && <span className={entry.montant != null && entry.montant === proposedPrice(entry.estimation) ? 'planner-estimate' : 'planner-note'}>
                  {entry.montant != null && entry.montant === proposedPrice(entry.estimation) ? 'Montant proposé' : `Estimation : ${money(entry.estimation)}`}</span>}
                {editable && !entry.datePrestation && draft.dateDebut && <Button kind="ghost"
                  onClick={() => changeProvider(index, { datePrestation: draft.dateDebut })}>Reprendre le début de l’événement</Button>}
                {editable && index >= providerDone && <Button kind="ghost" onClick={() => update('prestataires', draft.prestataires.filter((_, i) => i !== index))}><Trash2 size={14} />Retirer</Button>}
              </div>
            </fieldset>)}
            {editable && draft.prestataires.length < 6 && <Button kind="secondary" onClick={() => update('prestataires', [...draft.prestataires, { ...blankProvider }])}><Plus size={15} />Ajouter une prestation</Button>}
          </fieldset>
          </ReviewSection>
          {(editable || manualExpenses.length > 0) && <ReviewSection icon={ReceiptText}
            title={draft.expenseExecutionEnabled ? 'Dépenses prévues' : 'Frais à saisir séparément'}
            detail={`${manualExpenses.length} poste${manualExpenses.length === 1 ? '' : 's'} · ${money(manualTotalCents / 100)}`}>
          <fieldset disabled={!editable || Boolean(busy)}>
            <p className="planner-note">{draft.expenseExecutionEnabled
              ? 'Vérifiez les montants, catégories et dates. L’exécution crée ces dépenses dans Budget au statut Prévue, sans les payer ni les engager.'
              : 'Ce plan a été créé avant l’enregistrement automatique. Saisissez ces frais dans Budget.'}</p>
            {manualExpenses.map((entry, index) => <fieldset key={index} className="planner-fields planner-provider" disabled={index < expenseDone}>
              <legend>{index < expenseDone ? 'Créée dans Budget' : `Poste ${index + 1}`}</legend>
              <label>Poste<input value={entry.libelle} maxLength={255} onChange={e => changeManualExpense(index, { libelle: e.target.value })} /></label>
              <label>Estimation (MAD)<input type="number" min="0.01" step="0.01" placeholder="À estimer"
                value={entry.estimation ?? ''} onChange={e => changeManualExpense(index, { estimation: number(e.target.value) })} /></label>
              {draft.expenseExecutionEnabled && <>
                <label>Catégorie<input value={entry.categorie ?? ''} maxLength={100} onChange={e => changeManualExpense(index, { categorie: e.target.value })} /></label>
                <label>Date de dépense<input type="date" value={entry.dateDepense ?? ''} onChange={e => changeManualExpense(index, { dateDepense: e.target.value || null })} /></label>
              </>}
              {editable && index >= expenseDone && <Button kind="ghost" onClick={() => update('fraisAnnexes', manualExpenses.filter((_, i) => i !== index))}><Trash2 size={14} />Retirer</Button>}
            </fieldset>)}
            {editable && manualExpenses.length < 12 && <Button kind="secondary" onClick={() => update('fraisAnnexes', [...manualExpenses, { libelle: '', estimation: null, categorie: 'Autre', dateDepense: null }])}><Plus size={15} />Ajouter un poste</Button>}
          </fieldset>
          </ReviewSection>}
          {draft.remarques.length > 0 && <ReviewSection icon={Info} title="Hypothèses et remarques" detail={`${draft.remarques.length} note${draft.remarques.length === 1 ? '' : 's'}`}>
            <ul className="planner-remarks">{draft.remarques.map((note, i) => <li key={i}>{note}</li>)}</ul>
          </ReviewSection>}
        </div>
        <div className="planner-actions">
          <Button kind="secondary" disabled={Boolean(busy)} onClick={() => void perform('Actualisation…', () => plannerService.get(plan.id))}><RefreshCw size={14} aria-hidden="true" />Actualiser</Button>
          {editable && !receipts.length && <Button kind="danger" disabled={Boolean(busy)} onClick={() => void perform('Rejet…', () => plannerService.act(plan, 'reject'))}>Rejeter</Button>}
          {editable && <Button kind="secondary" disabled={Boolean(busy) || !dirty} onClick={() => void perform('Enregistrement…', () => plannerService.save(plan, draft))}>Enregistrer le brouillon</Button>}
        </div>
      </section>}
      </div>
      <aside className="planner-sidebar" aria-label="Suivi des plans">
        {reviewing ? <section className="card planner-side-card" aria-labelledby="planner-progress-title">
          <div className="planner-side-title">
            <span className="planner-symbol"><ListChecks size={17} aria-hidden="true" /></span>
            <div><h3 id="planner-progress-title">Exécution du plan</h3><p>{receipts.length} sur {plan.steps.length} étapes terminées</p></div>
          </div>
          <ol className="planner-steps" aria-label="Ordre d’exécution automatique">
            {plan.steps.map((step, index) => {
              const complete = step.resourceId != null
              const current = index === nextStepIndex
              const blocked = current && ['BLOCKED', 'REVIEW_REQUIRED'].includes(plan.state)
              return <li key={index} className={complete ? 'is-done' : blocked ? 'is-blocked' : current ? 'is-next' : undefined}
                aria-current={current && plan.state !== 'REJECTED' ? 'step' : undefined}>
                <span className="planner-step-mark" aria-hidden="true">{complete ? <Check size={14} /> : blocked ? <CircleAlert size={15} /> : index + 1}</span>
                <div><strong>{stepNames[step.kind]}</strong><small>{complete ? `Créé · n° ${step.resourceId}`
                  : blocked ? 'À vérifier' : current && plan.state === 'RUNNING' ? 'En cours' : 'Non exécuté'}</small></div>
              </li>
            })}
          </ol>
        </section> : <section className="card planner-side-card planner-guide" aria-labelledby="planner-guide-title">
          <div className="planner-side-title"><span className="planner-symbol"><ClipboardList size={17} aria-hidden="true" /></span>
            <div><h3 id="planner-guide-title">Du brief au plan</h3></div></div>
          <ol className="planner-steps">
            <li className="is-next"><span className="planner-step-mark" aria-hidden="true">1</span><div><strong>Décrivez votre événement</strong><small>Dates, participants et besoins.</small></div></li>
            <li><span className="planner-step-mark" aria-hidden="true">2</span><div><strong>Vérifiez la proposition</strong><small>Ajustez les choix et le budget.</small></div></li>
            <li><span className="planner-step-mark" aria-hidden="true">3</span><div><strong>Approuvez puis lancez</strong><small>Vous décidez quand le plan est exécuté.</small></div></li>
          </ol>
        </section>}
        <section className="card planner-side-card planner-recents" aria-labelledby="planner-history-title">
          <div className="planner-side-title">
            <span className="planner-symbol"><History size={17} aria-hidden="true" /></span>
            <div><h3 id="planner-history-title">Plans récents</h3><p>Reprenez un plan enregistré.</p></div>
          </div>
          {recent.length ? <ul>{recent.map(item => <li key={item.id}><button type="button" disabled={Boolean(busy)}
            aria-current={reviewing && plan.id === item.id ? 'true' : undefined}
            onClick={() => {
              if (plan?.id === item.id) setView('review')
              else void perform('Chargement…', () => plannerService.get(item.id), true)
            }}>
            <FileText size={15} aria-hidden="true" /><span className="planner-recent-copy"><strong>{item.titre || 'Plan sans titre'}</strong>
            <small>{states[item.state]}</small></span><ChevronRight size={15} aria-hidden="true" />
          </button></li>)}</ul> : <p className="planner-note planner-history-empty">Aucun plan enregistré.</p>}
        </section>
      </aside>
    </div>
  </div>
}
