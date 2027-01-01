// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../../api/errors'
import { getMyAccounts } from '../accounts/api'
import * as api from './api'
import { AiAnalysisSection, VaultCard } from './CoachPage'
import type { Vault } from './types'

vi.mock('./api')
vi.mock('../accounts/api')

const vault: Vault = {
  id: 'vault-1',
  vaultName: 'Maison',
  vaultType: 'GOAL',
  targetAmount: null,
  currentBalance: 100,
  autoTransferDate: null,
  hasCardLinked: false,
}
const account = (accountNumber: string, currency: 'MAD' | 'EUR') => ({
  id: accountNumber,
  accountNumber,
  customerId: 'c',
  accountType: 'CHECKING' as const,
  balance: 500,
  currency,
  status: 'ACTIVE' as const,
  createdAt: '2026-01-01T00:00:00Z',
})

let root: Root
let container: HTMLDivElement

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  container = document.createElement('div')
  document.body.append(container)
  root = createRoot(container)
})
afterEach(() => {
  act(() => root.unmount())
  container.remove()
  vi.resetAllMocks()
})

const flush = () => act(async () => new Promise((resolve) => setTimeout(resolve, 20)))

async function render(element: React.ReactNode) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  act(() =>
    root.render(
      <QueryClientProvider client={client}>
        <MemoryRouter>{element}</MemoryRouter>
      </QueryClientProvider>,
    ),
  )
  await flush()
}

function fill(selector: string, value: string) {
  const field = container.querySelector<HTMLInputElement | HTMLSelectElement>(selector)!
  const prototype = Object.getPrototypeOf(field) as object
  act(() => {
    Object.getOwnPropertyDescriptor(prototype, 'value')!.set!.call(field, value)
    field.dispatchEvent(
      new Event(field.tagName === 'SELECT' ? 'change' : 'input', { bubbles: true }),
    )
  })
}

async function click(text: string) {
  const button = Array.from(container.querySelectorAll('button')).find(
    (b) => b.textContent === text,
  )!
  act(() => button.click())
  await flush()
}

describe('VaultCard', () => {
  it('withdraws to a MAD account and retries an unknown outcome with the same key and code', async () => {
    vi.mocked(getMyAccounts).mockResolvedValue([account('EUR1', 'EUR'), account('MAD1', 'MAD')])
    vi.mocked(api.createVaultIntent).mockResolvedValue({
      intentId: 'i-1',
      vaultId: 'vault-1',
      amount: 40,
      scaChallengeMethod: 'PROVIDER_OTP',
      expiresAt: '2027-01-01T00:05:00Z',
    })
    vi.mocked(api.confirmVaultOperation)
      .mockRejectedValueOnce(new ApiError(503, 'SERVICE_UNAVAILABLE', ''))
      .mockResolvedValueOnce({ transactionId: 't', vaultId: 'vault-1', transferredAmount: 40 })

    await render(<VaultCard vault={vault} />)
    expect(container.querySelectorAll('#account-vault-1 option')).toHaveLength(1)
    fill('#operation-vault-1', 'unlock')
    fill('#lock-amount-vault-1', '40')
    await click('Retirer')
    expect(api.createVaultIntent).toHaveBeenCalledWith('vault-1', 'unlock', {
      amount: 40,
      accountNumber: 'MAD1',
    })

    fill('#sca-code-vault-1', '123456')
    await click('Confirmer')
    await click('Réessayer')

    const [first, second] = vi.mocked(api.confirmVaultOperation).mock.calls
    expect(second).toEqual(first)
    expect(first.slice(0, 4)).toEqual(['vault-1', 'unlock', 'i-1', '123456'])
    expect(container.textContent).toContain('rendus à votre compte')
  })

  it('refuses to withdraw more than the vault holds', async () => {
    vi.mocked(getMyAccounts).mockResolvedValue([account('MAD1', 'MAD')])
    await render(<VaultCard vault={vault} />)
    fill('#operation-vault-1', 'unlock')
    fill('#lock-amount-vault-1', '100.01')
    await click('Retirer')
    expect(api.createVaultIntent).not.toHaveBeenCalled()
    expect(container.textContent).toContain('ne contient pas ce montant')
  })
})

describe('AiAnalysisSection', () => {
  const consent = (policyVersion: string) =>
    vi
      .mocked(api.getConsent)
      .mockResolvedValue({ consented: true, policyVersion, consentedAt: null, revokedAt: null })

  it('sends the goal code', async () => {
    consent('2027-01')
    vi.mocked(api.analyzeBudget).mockResolvedValue({
      coachSummary: 'ok',
      verifiedAdvices: [],
      activeSubscriptions: [],
      potentialMonthlySavings: 0,
    })
    await render(<AiAnalysisSection />)
    fill('#expense-amount-0', '800')
    fill('select', 'VOYAGE')
    await click('Analyser mon budget')
    expect(vi.mocked(api.analyzeBudget).mock.calls[0][0]).toEqual({
      categorizedExpenses: { Logement: 800 },
      userFinancialGoal: 'VOYAGE',
    })
  })

  it('disables the goal until the policy that mentions it is accepted', async () => {
    consent('2026-12')
    await render(<AiAnalysisSection />)
    expect(container.querySelector('select')!.disabled).toBe(true)
  })
})
