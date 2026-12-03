import type { PlanDraft, SavedPlan } from '../services/plannerService'

export function proposedPrice(estimate: number | null) {
  if (estimate === null || !Number.isFinite(estimate) || estimate <= 0 || estimate > 9_999_999_999.99) return null
  const rounded = Number(estimate.toFixed(2))
  return rounded > 0 ? rounded : null
}

// Only used when opening a draft. Saving or reloading within the review must
// not replace a price that the reviewer deliberately cleared or changed.
export function prefillDraftPrices(plan: SavedPlan): PlanDraft {
  if (plan.state !== 'DRAFT' && plan.state !== 'BLOCKED') return plan.draft
  const done = plan.steps.filter(step => step.kind === 'PROVIDER' && step.resourceId != null).length
  return {
    ...plan.draft,
    prestataires: plan.draft.prestataires.map((row, index) => index < done || row.prestataireId === null || row.montant !== null
      ? row : { ...row, montant: proposedPrice(row.estimation) }),
  }
}
