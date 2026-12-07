import { Component, type ErrorInfo, type ReactNode } from 'react';
import { AlertOctagon } from 'lucide-react';

interface Props {
  children: ReactNode;
  /** Changing this key resets the boundary (e.g. on route change). */
  resetKey?: string;
}
interface State {
  error: Error | null;
}

export class ErrorBoundary extends Component<Props, State> {
  override state: State = { error: null };

  static getDerivedStateFromError(error: Error): State {
    return { error };
  }

  override componentDidCatch(error: Error, info: ErrorInfo): void {
    // Log the message and component stack only; never request payloads or tokens.
    console.error('LFT UI error:', error.message, info.componentStack);
  }

  override componentDidUpdate(prev: Props): void {
    if (prev.resetKey !== this.props.resetKey && this.state.error) this.setState({ error: null });
  }

  override render(): ReactNode {
    if (!this.state.error) return this.props.children;
    return (
      <div role="alert" className="m-6 rounded-md border border-down-500/30 bg-down-500/5 p-5">
        <div className="flex items-center gap-2 text-down-400">
          <AlertOctagon aria-hidden className="size-4" />
          <p className="text-sm font-semibold">This view failed to render.</p>
        </div>
        <p className="mt-2 text-[12.5px] text-ink-300">{this.state.error.message}</p>
        <button
          type="button"
          onClick={() => this.setState({ error: null })}
          className="mt-3 rounded-sm border border-ink-600 px-2.5 py-1 text-[12px] text-ink-100 hover:bg-ink-800"
        >
          Try again
        </button>
      </div>
    );
  }
}
