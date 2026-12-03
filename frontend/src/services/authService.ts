import axios, { type AxiosInstance } from 'axios'
import { apiBaseUrl } from './apiConfig'

export interface AuthUser { id: number; email: string; nom: string }
interface Session { accessToken: string; expiresAt: number; user: AuthUser }
const key = 'eventflow-session'
const api = axios.create({ baseURL: apiBaseUrl })
type LoginResponse = { accessToken: string; expiresIn: number; user: AuthUser }
type LoginChallenge = { challengeId: string; expiresIn: number }
export const clearSession = () => { sessionStorage.removeItem(key); window.dispatchEvent(new Event('eventflow-session')) }
export const getSession = (): Session | null => {
  try {
    const value = JSON.parse(sessionStorage.getItem(key) || 'null') as Session | null
    return value?.accessToken && value.expiresAt > Date.now() ? value : null
  } catch { return null }
}
const acceptSession = (data: LoginResponse) => {
  const session = { accessToken: data.accessToken, expiresAt: Date.now() + data.expiresIn * 1000, user: data.user }
  sessionStorage.setItem(key, JSON.stringify(session))
  window.dispatchEvent(new Event('eventflow-session'))
  return session
}
export const login = async (email: string, password: string): Promise<LoginChallenge | null> => {
  const { data } = await api.post<LoginResponse | LoginChallenge>('/auth/login', { email, password })
  if ('challengeId' in data) return data
  acceptSession(data)
  return null
}
export const verifyLoginTotp = async (challengeId: string, code: string) => {
  const { data } = await api.post<LoginResponse>('/auth/login/totp', { challengeId, code })
  acceptSession(data)
}
export const secureApi = (client: AxiosInstance) => {
  client.interceptors.request.use(config => {
    const session = getSession()
    if (session) config.headers.Authorization = `Bearer ${session.accessToken}`
    return config
  })
  client.interceptors.response.use(response => response, error => {
    if (error.response?.status === 401) clearSession()
    return Promise.reject(error)
  })
}

export type AccountTotpStatus = { enabled: boolean; managed: boolean }
export type AccountTotpSetup = { secret: string; email: string; expiresIn: number }
const securityApi = axios.create({ baseURL: apiBaseUrl })
secureApi(securityApi)

export const accountTotp = {
  status: async () => (await securityApi.get<AccountTotpStatus>('/auth/totp')).data,
  setup: async (password: string) => (await securityApi.post<AccountTotpSetup>('/auth/totp/setup', { password })).data,
  enable: async (code: string) => (await securityApi.post<AccountTotpStatus>('/auth/totp/enable', { code })).data,
  disable: async (password: string, code: string) => (await securityApi.post<AccountTotpStatus>('/auth/totp/disable', { password, code })).data,
}
