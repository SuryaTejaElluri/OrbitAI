import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { Markdown, parseMarkdown } from './markdown'
import { relativeTime } from './time'

describe('markdown', () => {
  it('parses headings, lists, paragraphs and gaps', () => {
    expect(parseMarkdown("## Plan\n\n1. **Define scope**\n   - List what's left\n- Ship it\n\nGood luck!\n\n")).toEqual([
      { kind: 'heading', text: 'Plan' },
      { kind: 'gap' },
      { kind: 'item', marker: '1.', text: '**Define scope**', level: 0 },
      { kind: 'item', marker: '•', text: "List what's left", level: 1 },
      { kind: 'item', marker: '•', text: 'Ship it', level: 0 },
      { kind: 'gap' },
      { kind: 'paragraph', text: 'Good luck!' },
    ])
  })

  it('renders bold and code, and never injects HTML from model output', () => {
    const { container } = render(<Markdown text={'Use **bold** and `code` <img src=x onerror=alert(1)> 2 * 3'} />)
    expect(screen.getByText('bold').tagName).toBe('STRONG')
    expect(screen.getByText('code').tagName).toBe('CODE')
    expect(container.querySelector('img')).toBeNull()
    expect(container.textContent).toContain('<img src=x onerror=alert(1)>')
  })
})

describe('relativeTime', () => {
  const now = new Date('2026-12-18T12:00:00Z')
  it.each([
    ['2026-12-18T11:59:40.123456Z', 'just now'],
    ['2026-12-18T11:55:00Z', '5 min ago'],
    ['2026-12-18T09:00:00Z', '3 h ago'],
    ['2026-12-16T12:00:00Z', '2 d ago'],
    ['2026-10-01T12:00:00Z', '2026-10-01'],
    ['garbage', ''],
  ])('%s -> %s', (iso, expected) => {
    expect(relativeTime(iso, now)).toBe(expected)
  })
})
