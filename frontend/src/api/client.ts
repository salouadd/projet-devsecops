import axios from 'axios'
import { toApiError } from './errors'
import { authStorageKey } from '../auth/storage'
import { newUuid } from '../lib/uuid'

type UnauthorizedHandler = () => void

let accessTokenProvider: () => string | null = () => null
let unauthorizedHandler: UnauthorizedHandler = () => undefined

const logoutPath = '/api/users/logout'

export const apiClient = axios.create({
  baseURL: '',
  timeout: 10_000,
})

export function configureApiAuth(
  getAccessToken: () => string | null,
  onUnauthorized: UnauthorizedHandler,
): void {
  accessTokenProvider = getAccessToken
  unauthorizedHandler = onUnauthorized
}

/** Révoque le jeton côté serveur. Sans effet sur la session du navigateur, que l'appelant ferme dans tous les cas. */
export async function revokeToken(token: string): Promise<void> {
  await apiClient.post(logoutPath, undefined, { headers: { Authorization: `Bearer ${token}` } })
}

apiClient.interceptors.request.use((config) => {
  const token = accessTokenProvider() ?? sessionStorage.getItem(authStorageKey)
  // La déconnexion envoie elle-même le jeton à révoquer : il n'est déjà plus dans la session
  if (token && config.url !== logoutPath) config.headers.set('Authorization', `Bearer ${token}`)

  config.headers.delete('X-User-Id')
  config.headers.delete('X-User-Role')
  config.headers.set('X-Trace-Id', newUuid())
  return config
})

apiClient.interceptors.response.use(
  (response) => response,
  (error: unknown) => {
    const apiError = toApiError(error)
    if (apiError.status === 401 && axios.isAxiosError(error) && error.config?.url !== logoutPath) {
      const authorization = error.config?.headers?.get('Authorization')
      if (typeof authorization === 'string' && authorization.startsWith('Bearer ')) {
        unauthorizedHandler()
      }
    }
    return Promise.reject(apiError)
  },
)
