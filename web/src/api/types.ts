// Mirrors docs/API_CONTRACTS.md (backend /api/v1).

export interface TokenPair {
  access_token: string
  refresh_token: string | null // always null for the web client (httpOnly cookie instead)
  token_type: string
  expires_in: number
}

export interface User {
  id: string
  email: string
  display_name: string | null
  created_at: string
}

export interface Message {
  id: string
  role: 'user' | 'assistant' | 'system'
  content: string
  channel: string
  created_at: string
}

export interface ChatResponse {
  conversation_id: string
  user_message: Message
  assistant_message: Message
}

export interface Conversation {
  id: string
  title: string
  created_at: string
  updated_at: string
  message_count: number
}

export interface ConversationDetail extends Conversation {
  messages: Message[]
}

export interface ConversationList {
  items: Conversation[]
  total: number
}

export interface Health {
  status: string
  version: string
}
