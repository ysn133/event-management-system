import { useEffect, useState, type FormEvent } from 'react'
import axios from 'axios'
import { ShieldCheck } from 'lucide-react'
import { QRCodeSVG } from 'qrcode.react'
import { accountTotp, type AccountTotpSetup, type AccountTotpStatus } from '../services/authService'
import { Badge, Button, CardHead, Modal } from './ui'
import './account-security-settings.css'

export default function AccountSecuritySettings({ flash }: { flash: (message: string) => void }) {
  const [status, setStatus] = useState<AccountTotpStatus | null>(null)
  const [loadError, setLoadError] = useState(false)
  const [revision, setRevision] = useState(0)
  const [step, setStep] = useState<'password' | 'link' | 'disable' | null>(null)
  const [setup, setSetup] = useState<AccountTotpSetup | null>(null)
  const [password, setPassword] = useState('')
  const [code, setCode] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    let active = true
    setLoadError(false)
    void accountTotp.status()
      .then(next => { if (active) setStatus(next) })
      .catch(() => { if (active) setLoadError(true) })
    return () => { active = false }
  }, [revision])

  function changeStep(next: typeof step) {
    setStep(next); setSetup(null); setPassword(''); setCode(''); setError('')
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!step || busy) return
    setBusy(true); setError('')
    try {
      if (step === 'password') {
        setSetup(await accountTotp.setup(password))
        setPassword('')
        setStep('link')
      } else {
        const result = step === 'link' ? await accountTotp.enable(code) : await accountTotp.disable(password, code)
        setStatus(result)
        changeStep(null)
        flash(result.enabled ? 'Vérification en deux étapes activée' : 'Vérification en deux étapes désactivée')
      }
    } catch (failure) {
      const http = axios.isAxiosError(failure) ? failure.response?.status : undefined
      if (http === 410) {
        changeStep('password')
        setError('La configuration a expiré. Ressaisissez votre mot de passe pour afficher un nouveau QR code.')
      } else if (http === 409) {
        changeStep(null)
        setRevision(value => value + 1)
      } else if (http === 429) {
        setError('Trop de tentatives. Patientez une minute avant de réessayer.')
      } else if (http === 403) {
        setError(step === 'password' ? 'Le mot de passe actuel est incorrect.'
          : step === 'link' ? 'Le code est invalide. Vérifiez votre application et réessayez.'
          : 'Mot de passe ou code incorrect. Si vous venez de vous connecter, attendez le code suivant.')
      } else {
        setError('La modification a échoué. Réessayez dans un instant.')
      }
    } finally {
      setBusy(false)
    }
  }

  const uri = setup && `otpauth://totp/EventFlow:${encodeURIComponent(setup.email)}?secret=${setup.secret}&issuer=EventFlow&algorithm=SHA1&digits=6&period=30`

  return <>
    <section className="card settings-card account-security-card">
      <CardHead title="Sécurité" subtitle="Protégez la connexion à votre compte EventFlow." />
      <div className="account-security-content">
        <span className="account-security-icon"><ShieldCheck size={20} aria-hidden="true" /></span>
        <div className="account-security-description">
          <h4>Vérification en deux étapes {status && <Badge tone={status.enabled ? 'green' : 'gray'}>{status.enabled ? 'Activée' : 'Désactivée'}</Badge>}</h4>
          <p>{status?.managed ? 'La vérification de ce compte de démonstration est configurée sur le serveur.'
            : 'Demandez un code à six chiffres de votre application d’authentification à chaque nouvelle connexion.'}</p>
        </div>
        {status && !status.managed && <Button kind={status.enabled ? 'secondary' : 'primary'}
          onClick={() => changeStep(status.enabled ? 'disable' : 'password')}>{status.enabled ? 'Désactiver' : 'Configurer'}</Button>}
      </div>
      {loadError && <div className="account-security-feedback" role="alert">Impossible de charger les paramètres de sécurité.
        <Button kind="ghost" onClick={() => setRevision(value => value + 1)}>Réessayer</Button>
      </div>}
      {!status && !loadError && <p className="description" role="status">Chargement des paramètres de sécurité…</p>}
    </section>
    {step && <Modal title={step === 'disable' ? 'Désactiver la vérification en deux étapes' : 'Configurer la vérification en deux étapes'}
      onClose={() => { if (!busy) changeStep(null) }}>
      <form className="form-grid account-security-form" onSubmit={submit}>
        {step === 'password' && <p className="full">Confirmez votre mot de passe pour associer une application d’authentification.</p>}
        {step === 'disable' && <p className="full">Confirmez votre mot de passe et un code récent. Votre prochaine connexion ne demandera plus de code.</p>}
        {step !== 'link' && <label className="full">Mot de passe actuel
          <input type="password" autoComplete="current-password" maxLength={72} required value={password} onChange={event => setPassword(event.target.value)} />
        </label>}
        {step === 'link' && setup && uri && <div className="full account-security-pair">
          <QRCodeSVG value={uri} size={166} marginSize={4} title="QR code de configuration EventFlow" />
          <div>
            <p>Scannez ce QR code dans votre application d’authentification, puis saisissez le code affiché. La configuration expire après {Math.round(setup.expiresIn / 60)} minutes.</p>
            <details><summary>Saisir la clé manuellement</summary><code>{setup.secret}</code></details>
          </div>
        </div>}
        {step !== 'password' && <label className="full">Code de vérification
          <input type="text" inputMode="numeric" autoComplete="one-time-code" pattern="[0-9]{6}" maxLength={6} required
            value={code} onChange={event => setCode(event.target.value.replace(/\D/g, ''))} placeholder="000000" />
        </label>}
        {error && <p className="full warning" role="alert">{error}</p>}
        <div className="form-actions full">
          <Button kind="secondary" disabled={busy} onClick={() => changeStep(null)}>Annuler</Button>
          <Button type="submit" kind={step === 'disable' ? 'danger' : 'primary'} disabled={busy}>
            {busy ? 'Vérification…' : step === 'password' ? 'Continuer' : step === 'link' ? 'Activer' : 'Désactiver'}
          </Button>
        </div>
      </form>
    </Modal>}
  </>
}
