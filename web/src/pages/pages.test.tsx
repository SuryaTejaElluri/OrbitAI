import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { AuthProvider } from '../auth/AuthContext'
import { fakeServer, json } from '../test/fakeServer'
import { Chat } from './Assistant'
import { SignInPage } from './SignIn'

const tokens = { access_token: 'a', refresh_token: null, token_type: 'bearer', expires_in: 900 }
const msg = (id: string, role: 'user' | 'assistant', content: string) => ({ id, role, content, channel: 'text', created_at: '2026-12-18T10:00:00Z' })

describe('sign-in page', () => {
  it('validates before calling the server', async () => {
    const server = fakeServer({ 'POST auth/refresh': () => json(401, {}) })
    render(
      <AuthProvider>
        <SignInPage />
      </AuthProvider>,
    )
    await userEvent.type(screen.getByLabelText('Email'), 'not-an-email')
    await userEvent.click(screen.getAllByRole('button', { name: 'Sign in' }).at(-1)!) // the submit button, not the mode toggle

    expect(await screen.findByText('Enter a valid email address.')).toBeInTheDocument()
    expect(screen.getByText('Enter your password.')).toBeInTheDocument()
    expect(server.calls.some((c) => c.key === 'POST auth/login')).toBe(false)
  })

  it('requires 8 characters when creating an account', async () => {
    fakeServer({ 'POST auth/refresh': () => json(401, {}) })
    render(
      <AuthProvider>
        <SignInPage />
      </AuthProvider>,
    )
    await userEvent.click(screen.getByRole('button', { name: 'Create account', pressed: false }))
    await userEvent.type(screen.getByLabelText('Email'), 'ada@example.com')
    await userEvent.type(screen.getByLabelText('Password'), 'short')
    await userEvent.click(screen.getAllByRole('button', { name: 'Create account' }).at(-1)!)

    expect(await screen.findByText('Use at least 8 characters.')).toBeInTheDocument()
  })

  it('shows the server message on wrong credentials', async () => {
    fakeServer({
      'POST auth/refresh': () => json(401, {}),
      'POST auth/login': () => json(401, { error: { code: 'invalid_credentials', message: 'Email or password is incorrect.' } }),
    })
    render(
      <AuthProvider>
        <SignInPage />
      </AuthProvider>,
    )
    await userEvent.type(screen.getByLabelText('Email'), 'ada@example.com')
    await userEvent.type(screen.getByLabelText('Password'), 'wrong-password')
    await userEvent.keyboard('{Enter}')

    expect(await screen.findByRole('alert')).toHaveTextContent('Email or password is incorrect.')
  })
})

describe('chat', () => {
  async function signedIn() {
    await api.signIn('ada@example.com', 'pw')
  }

  it('sends with Enter, shows the reply, and reports the new conversation', async () => {
    fakeServer({
      'POST auth/login': () => json(200, tokens),
      'POST chat': () => json(200, { conversation_id: 'c1', user_message: msg('u1', 'user', 'Hello'), assistant_message: msg('a1', 'assistant', '**Hi** there') }),
    })
    await signedIn()
    const onCreated = vi.fn()
    render(
      <MemoryRouter>
        <Chat conversationId={null} onCreated={onCreated} onActivity={() => {}} />
      </MemoryRouter>,
    )

    await userEvent.type(screen.getByLabelText('Message OrbitAI'), 'Hello{Enter}')

    expect(await screen.findByText('Hi')).toBeInTheDocument()
    expect(screen.getByText('Hello', { selector: '.msg-user' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Hello' })).toBeInTheDocument() // conversation title
    expect(onCreated).toHaveBeenCalledWith('c1')
  })

  it('gives the text back and shows an error when sending fails', async () => {
    fakeServer({
      'POST auth/login': () => json(200, tokens),
      'POST chat': () => json(502, { error: { code: 'llm_unavailable', message: 'The AI provider is unavailable. Try again.' } }),
    })
    await signedIn()
    render(
      <MemoryRouter>
        <Chat conversationId={null} onCreated={() => {}} onActivity={() => {}} />
      </MemoryRouter>,
    )

    await userEvent.type(screen.getByLabelText('Message OrbitAI'), 'Hello{Enter}')

    expect(await screen.findByRole('alert')).toHaveTextContent('The AI provider is unavailable. Try again.')
    await waitFor(() => expect(screen.getByLabelText('Message OrbitAI')).toHaveValue('Hello'))
  })

  it('Shift+Enter adds a new line instead of sending', async () => {
    const server = fakeServer({ 'POST auth/login': () => json(200, tokens) })
    await signedIn()
    render(
      <MemoryRouter>
        <Chat conversationId={null} onCreated={() => {}} onActivity={() => {}} />
      </MemoryRouter>,
    )
    await userEvent.type(screen.getByLabelText('Message OrbitAI'), 'line one{Shift>}{Enter}{/Shift}line two')
    expect(screen.getByLabelText('Message OrbitAI')).toHaveValue('line one\nline two')
    expect(server.calls.some((c) => c.key === 'POST chat')).toBe(false)
  })
})
