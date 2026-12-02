// The one "couldn't load" screen: a plain message, Try again, Back where there is somewhere to go back to, and a quiet
// line when a retry is already scheduled. Only a 404 is "not found" (notFound: no Try again). See lib/loadError.ts.
import { useEffect, useState, type ReactNode } from "react";
import { retryLine, secondsUntil } from "../lib/loadError";
import "./LoadError.css";

interface Props {
  title: string;
  message: string;
  /** When the next automatic retry fires (ms since epoch); omit when none is scheduled. */
  retryAt?: number | null;
  onRetry?: () => void;
  onBack?: () => void;
  /** Rendered inside another screen's overlay instead of as a page. */
  inline?: boolean;
  children?: ReactNode;
}

export function LoadError({ title, message, retryAt, onRetry, onBack, inline, children }: Props) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (retryAt == null) return;
    setNow(Date.now());
    const t = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, [retryAt]);
  const line = onRetry ? retryLine(secondsUntil(retryAt, now)) : null;
  return (
    <div className={`load-error${inline ? " inline" : ""}`} role="alert">
      <h2>{title}</h2>
      <p className="load-error-msg">{message}</p>
      {line && <p className="load-error-retry">{line}</p>}
      {children}
      <div className="load-error-actions">
        {onRetry && (
          <button className="btn primary" data-nav data-autofocus onClick={onRetry}>
            Try again
          </button>
        )}
        {onBack && (
          <button className="btn" data-nav data-autofocus={onRetry ? undefined : true} onClick={onBack}>
            Back
          </button>
        )}
      </div>
    </div>
  );
}
