// Home: a quiet, dismissable "Your IPTV login expires in N days." Once per day per state per person. Not a focus target until
// reached by moving down (it sits after the rows). Reads the shared login health only; never makes a request.
import { useState } from "react";
import { dismissLogin, readDismissal, useLoginHealth } from "../api/loginHealth";
import { homeText, showHomeLine } from "../lib/loginHealth";

export function IptvLoginNote() {
  const login = useLoginHealth();
  const [, bump] = useState(0);
  if (!showHomeLine(login, readDismissal(), Date.now())) return null;
  return (
    <p className="taste-note login-note" role="status">
      {homeText(login)}{" "}
      <button
        className="btn small"
        data-nav
        onClick={() => {
          dismissLogin(login!.state);
          bump((n) => n + 1);
        }}
      >
        Dismiss
      </button>
    </p>
  );
}
