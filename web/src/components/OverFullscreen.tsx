// While a player is fullscreen the browser draws only that element, so a message mounted beside it is invisible. This puts its
// children inside the fullscreen element for as long as there is one, else leaves them where they are.
import { useEffect, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";

export function OverFullscreen({ children }: { children: ReactNode }) {
  const [host, setHost] = useState<Element | null>(() => document.fullscreenElement);
  useEffect(() => {
    const on = () => setHost(document.fullscreenElement);
    document.addEventListener("fullscreenchange", on);
    return () => document.removeEventListener("fullscreenchange", on);
  }, []);
  return host ? createPortal(children, host) : <>{children}</>;
}
