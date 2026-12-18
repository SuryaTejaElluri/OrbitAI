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

export interface Action {
  tool: string
  agent: string
  status: 'success' | 'failed' | 'awaiting_approval' | 'suggested' | string
  summary: string
}

export interface PendingApproval {
  id: string
  tool: string
  agent: string
  summary: string
  risk: string
}

export interface ChatResponse {
  conversation_id: string
  user_message: Message
  assistant_message: Message
  actions?: Action[]
  pending_approvals?: PendingApproval[]
}

export interface Memory {
  id: string
  content: string
  kind: string
  importance: number
  pinned: boolean
  source: string
  created_at: string
  score?: number | null
}

export interface MemoryList {
  items: Memory[]
  total: number
}

export interface Suggestion {
  id: string
  content: string
  kind: string
  reason: string | null
  created_at: string
}

export interface DocumentInfo {
  id: string
  filename: string
  mime_type: string
  size_bytes: number
  chunk_count: number
  char_count: number
  created_at: string
}

export interface Passage {
  document_id: string
  filename: string
  part: number
  content: string
  score: number
}

export interface Task {
  id: string
  title: string
  notes: string | null
  status: 'todo' | 'done' | 'cancelled'
  priority: 'low' | 'medium' | 'high' | 'urgent'
  due_at: string | null
  remind_at: string | null
  source: string
  action?: TaskAction | null
  created_at: string
}

export interface ToolExecution {
  id: string
  agent: string
  tool_name: string
  risk: string
  status: string
  result_summary: string | null
  created_at: string
}

export interface AgentRun {
  id: string
  request: string
  agents: string[]
  status: string
  steps: number
  started_at: string
  tools: ToolExecution[]
}

export interface ApprovalItem {
  id: string
  tool_name: string
  summary: string
  status: string
  result_summary: string | null
  created_at: string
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

export interface Device {
  id: string
  name: string
  platform: 'android' | 'web' | 'windows' | 'wear'
  app_version: string | null
  has_push: boolean
  online: boolean
  last_seen_at: string
  created_at: string
}

export interface DeviceAction {
  type: 'open_app' | 'call'
  target: string
}

export interface TaskAction {
  type: 'call'
  contact: string
}
