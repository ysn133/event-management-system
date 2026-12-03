import axios from 'axios'
import { secureApi } from './authService'
import { apiBaseUrl } from './apiConfig'

export type ModelProvider = 'deepseek' | 'openai'
export type PlanState = 'DRAFT' | 'APPROVED' | 'RUNNING' | 'BLOCKED' | 'REVIEW_REQUIRED' | 'COMPLETED' | 'REJECTED'
export type ProviderProposal = {
  prestataireId: number | null; prestation: string | null; datePrestation: string | null
  estimation: number | null; montant: number | null
}
export type ManualExpense = { libelle: string; estimation: number | null; categorie?: string | null; dateDepense?: string | null }
export type PlanDraft = {
  titre: string | null; description: string | null; lieu: string | null; dateDebut: string | null; dateFin: string | null
  attendanceMin: number | null; attendanceMax: number | null; montantTotal: number | null; depassementAutorise: boolean | null
  roomRequested: boolean | null; salleId: number | null; prixSalle: number | null; prestataires: ProviderProposal[]; remarques: string[]
  fraisAnnexes?: ManualExpense[]
  expenseExecutionEnabled?: boolean
}
export type Summary = { id: string; revision: number; state: PlanState; titre: string | null }
export type SavedPlan = Omit<Summary, 'titre'> & {
  provider: ModelProvider; draft: PlanDraft; issues: string[]; problem: string | null
  catalogue: {
    salles: { id: number; nom: string; capacite: number; adresse: string; tarif: number }[]
    prestataires: { id: number; nom: string; typeService: string; tarif: number }[]
  }
  steps: { kind: 'EVENT' | 'BUDGET' | 'ROOM' | 'PROVIDER' | 'EXPENSE'; resourceId: number | null }[]
}

const api = axios.create({ baseURL: `${apiBaseUrl}/evenements/plans`, timeout: 32000 })
secureApi(api)

export const plannerService = {
  config: async () => (await api.get<{providers: ModelProvider[]}>('/configuration')).data,
  recent: async () => (await api.get<Summary[]>('')).data,
  get: async (id: string) => (await api.get<SavedPlan>(`/${id}`)).data,
  generate: async (brief: string, provider: ModelProvider, budgetMaxMad: number | null) =>
    (await api.post<SavedPlan>('', { brief, provider, budgetMaxMad })).data,
  save: async (plan: SavedPlan, draft: PlanDraft) => (await api.put<SavedPlan>(`/${plan.id}`, { revision: plan.revision, draft })).data,
  act: async (plan: SavedPlan, action: 'approve' | 'reject' | 'run' | 'retry-expense') =>
    (await api.post<SavedPlan>(`/${plan.id}/${action}`, { revision: plan.revision })).data,
}

export function plannerError(reason: unknown) {
  if (!axios.isAxiosError(reason)) return 'L’opération n’a pas abouti.'
  return reason.response?.data?.message || 'Impossible de joindre l’assistant. Rechargez le plan avant de réessayer.'
}
