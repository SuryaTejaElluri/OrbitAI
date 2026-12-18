import type { ReactNode } from 'react'

/**
 * Minimal, safe Markdown for AI replies: headings, bullet/numbered lists, paragraphs, **bold** and
 * `code`. Output is React elements (never raw HTML), so model output can't inject markup.
 * Same rules as the Android app (ui/components/Markdown.kt).
 */
export type Block =
  | { kind: 'heading'; text: string }
  | { kind: 'item'; marker: string; text: string; level: number }
  | { kind: 'paragraph'; text: string }
  | { kind: 'gap' }

const NUMBERED = /^(\s*)(\d+)[.)]\s+(.*)$/
const BULLET = /^(\s*)[-*•]\s+(.*)$/
const HEADING = /^#{1,6}\s+(.*)$/

export function parseMarkdown(text: string): Block[] {
  const blocks: Block[] = []
  for (const raw of text.replace(/\r\n/g, '\n').split('\n')) {
    const line = raw.trimEnd()
    let m: RegExpMatchArray | null
    if (!line.trim()) {
      if (blocks.length && blocks[blocks.length - 1].kind !== 'gap') blocks.push({ kind: 'gap' })
    } else if ((m = line.trimStart().match(HEADING))) {
      blocks.push({ kind: 'heading', text: m[1] })
    } else if ((m = line.match(NUMBERED))) {
      blocks.push({ kind: 'item', marker: `${m[2]}.`, text: m[3], level: Math.floor(m[1].length / 2) })
    } else if ((m = line.match(BULLET))) {
      blocks.push({ kind: 'item', marker: '•', text: m[2], level: Math.floor(m[1].length / 2) })
    } else {
      blocks.push({ kind: 'paragraph', text: line.trim() })
    }
  }
  while (blocks.length && blocks[blocks.length - 1].kind === 'gap') blocks.pop()
  return blocks
}

export function renderInline(text: string): ReactNode[] {
  const out: ReactNode[] = []
  let buffer = ''
  let i = 0
  const flush = () => {
    if (buffer) out.push(buffer)
    buffer = ''
  }
  while (i < text.length) {
    if (text.startsWith('**', i)) {
      const end = text.indexOf('**', i + 2)
      if (end > i + 2) {
        flush()
        out.push(<strong key={out.length}>{text.slice(i + 2, end)}</strong>)
        i = end + 2
        continue
      }
    }
    if (text[i] === '`') {
      const end = text.indexOf('`', i + 1)
      if (end > i + 1) {
        flush()
        out.push(<code key={out.length}>{text.slice(i + 1, end)}</code>)
        i = end + 1
        continue
      }
    }
    buffer += text[i]
    i++
  }
  flush()
  return out
}

export function Markdown({ text }: { text: string }) {
  return (
    <div className="md">
      {parseMarkdown(text).map((block, i) => {
        switch (block.kind) {
          case 'heading':
            return <h3 key={i}>{renderInline(block.text)}</h3>
          case 'paragraph':
            return <p key={i}>{renderInline(block.text)}</p>
          case 'item':
            return (
              <div key={i} className="li" style={{ paddingLeft: block.level * 20 }}>
                <span className="marker" aria-hidden="true">
                  {block.marker}
                </span>
                <span>{renderInline(block.text)}</span>
              </div>
            )
          case 'gap':
            return <div key={i} className="gap" />
        }
      })}
    </div>
  )
}
