/**
 * Version de la politique de confidentialité du Coach acceptée par le client.
 * À incrémenter quand le texte ci-dessous change : les clients devront alors renouveler leur consentement.
 */
export const PRIVACY_POLICY_VERSION = '2027-01'

// Ce que l'analyse IA reçoit réellement (voir AiExpenseAuditorService côté financial-coach-service)
export const aiDataUsed = [
  'Le montant de vos dépenses par catégorie (logement, alimentation, transport…), arrondi et en MAD',
  'L’objectif que vous choisissez dans la liste, si vous en choisissez un',
]

/** Objectifs reconnus par le serveur (FinancialGoal.java) : seul le code est envoyé, jamais un texte libre. */
export const financialGoals = [
  { code: 'EPARGNE_PRECAUTION', label: 'Constituer une épargne de précaution' },
  { code: 'ACHAT_LOGEMENT', label: 'Acheter un logement' },
  { code: 'REMBOURSEMENT_DETTE', label: 'Rembourser une dette plus vite' },
  { code: 'VOYAGE', label: 'Financer un voyage' },
  { code: 'ETUDES', label: 'Financer des études' },
  { code: 'RETRAITE', label: 'Préparer la retraite' },
] as const

export const aiDataNeverUsed = [
  'Votre nom, votre e-mail ou votre numéro de téléphone',
  'Vos IBAN et numéros de compte',
  'Le détail de vos opérations (libellés, dates, bénéficiaires)',
]
