import '@testing-library/jest-dom/vitest';
import { afterEach } from 'vitest';
import { cleanup } from '@testing-library/react';

// Node 26 ships an experimental global `localStorage` that shadows jsdom's and is
// undefined without --localstorage-file. Tests get a spec-shaped in-memory Storage.
function memoryStorage(): Storage {
  const m = new Map<string, string>();
  return {
    get length() {
      return m.size;
    },
    clear: () => m.clear(),
    getItem: (k) => (m.has(k) ? m.get(k)! : null),
    key: (i) => [...m.keys()][i] ?? null,
    removeItem: (k) => void m.delete(k),
    setItem: (k, v) => void m.set(k, String(v)),
  };
}
for (const key of ['localStorage', 'sessionStorage'] as const) {
  let usable = false;
  try {
    usable = typeof window[key]?.getItem === 'function';
  } catch {
    usable = false;
  }
  if (!usable) Object.defineProperty(window, key, { value: memoryStorage(), configurable: true });
}

// jsdom has no ResizeObserver; Recharts' ResponsiveContainer needs one.
if (typeof globalThis.ResizeObserver === 'undefined') {
  globalThis.ResizeObserver = class {
    observe() {}
    unobserve() {}
    disconnect() {}
  } as unknown as typeof ResizeObserver;
}

afterEach(() => {
  cleanup();
  window.sessionStorage.clear();
});
