import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterEach, vi } from 'vitest'
import { __resetForTests } from '../api/client'

afterEach(() => {
  cleanup()
  __resetForTests()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

// jsdom doesn't implement scrolling.
Element.prototype.scrollTo = function scrollTo() {}
