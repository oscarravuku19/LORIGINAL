import { describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ConfirmDialog } from './ConfirmDialog';
import { ApiError } from '../../lib/errors';

describe('ConfirmDialog', () => {
  it('renders nothing while closed', () => {
    render(<ConfirmDialog open={false} title="T" description="D" confirmLabel="Go" onConfirm={vi.fn()} onClose={vi.fn()} />);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('is a labelled modal dialog that sends nothing until confirmed', async () => {
    const onConfirm = vi.fn().mockResolvedValue('Done by backend.');
    render(<ConfirmDialog open title="Run it?" description="Explains the effect." confirmLabel="Go" onConfirm={onConfirm} onClose={vi.fn()} />);
    const dialog = screen.getByRole('dialog', { name: 'Run it?' });
    expect(dialog).toHaveAttribute('aria-modal', 'true');
    expect(dialog).toHaveAccessibleDescription('Explains the effect.');
    expect(onConfirm).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: 'Go' }));
    expect(onConfirm).toHaveBeenCalledWith('');
    expect(await screen.findByText(/Backend: Done by backend\./)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Go' })).not.toBeInTheDocument();
  });

  it('shows the backend error message and allows a retry', async () => {
    const onConfirm = vi.fn().mockRejectedValueOnce(new ApiError('forbidden', 'Execution is disabled.', 403)).mockResolvedValue('ok');
    render(<ConfirmDialog open title="T" description="D" confirmLabel="Go" onConfirm={onConfirm} onClose={vi.fn()} />);
    await userEvent.click(screen.getByRole('button', { name: 'Go' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Execution is disabled.');
    await userEvent.click(screen.getByRole('button', { name: 'Go' }));
    expect(onConfirm).toHaveBeenCalledTimes(2);
  });

  it('keeps confirm disabled until a reason is given and passes the trimmed reason', async () => {
    const onConfirm = vi.fn().mockResolvedValue(undefined);
    render(<ConfirmDialog open title="T" description="D" confirmLabel="Go" requireReason onConfirm={onConfirm} onClose={vi.fn()} />);
    expect(screen.getByRole('button', { name: 'Go' })).toBeDisabled();
    await userEvent.type(screen.getByLabelText('Reason'), '  because  ');
    await userEvent.click(screen.getByRole('button', { name: 'Go' }));
    expect(onConfirm).toHaveBeenCalledWith('because');
  });

  it('closes on Escape and on Cancel without confirming', async () => {
    const onClose = vi.fn();
    const onConfirm = vi.fn();
    render(<ConfirmDialog open title="T" description="D" confirmLabel="Go" onConfirm={onConfirm} onClose={onClose} />);
    await userEvent.keyboard('{Escape}');
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(onClose).toHaveBeenCalledTimes(2);
    expect(onConfirm).not.toHaveBeenCalled();
  });
});
