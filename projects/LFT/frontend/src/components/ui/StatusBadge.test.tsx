import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import { StatusBadge } from './StatusBadge';
import type { OpStatus } from '../../domain/status';

describe('StatusBadge', () => {
  const all: OpStatus[] = ['RUNNING', 'STOPPED', 'PAUSED', 'WARNING', 'ERROR', 'DISABLED', 'UNKNOWN'];

  it.each(all)('renders %s as visible text and an accessible label', (s) => {
    render(<StatusBadge status={s} label="Trade execution" />);
    const el = screen.getByRole('status', { name: `Trade execution: ${s}` });
    expect(el).toHaveTextContent(s);
  });
});
