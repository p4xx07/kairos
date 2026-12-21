import { defineMessages } from "../i18n";

export default defineMessages({
  loadError: "Could not load signed-in devices",
  revokeError: "Could not sign out the device",
  heading: "Signed-in devices",
  intro: "Phones that signed in with the browser. Each one works like your own sign-in. A new password signs them all out.",
  lost: "Signing a phone out here also ends the share links and bundles made on it. If the phone was lost, remove it here and also change your password.",
  none: "No phone is signed in with the browser.",
  signedIn: (date: string) => `signed in ${date}`,
  lastUsed: (date: string) => `last used ${date}`,
  neverUsed: "never used",
  expires: (date: string) => `signs out on ${date} if unused`,
  revokeLabel: (name: string) => `Sign out ${name}`,
  revoke: "Sign out",
}, {
  loadError: "Impossibile caricare i dispositivi connessi",
  revokeError: "Impossibile disconnettere il dispositivo",
  heading: "Dispositivi connessi",
  intro: "Telefoni che hanno effettuato l'accesso con il browser. Ognuno funziona come il tuo accesso. Una nuova password li disconnette tutti.",
  lost: "Disconnettere qui un telefono revoca anche i link e i pacchetti condivisi creati da quel telefono. Se il telefono è stato perso, rimuovilo qui e cambia anche la password.",
  none: "Nessun telefono ha effettuato l'accesso con il browser.",
  signedIn: (date: string) => `accesso il ${date}`,
  lastUsed: (date: string) => `ultimo uso ${date}`,
  neverUsed: "mai usato",
  expires: (date: string) => `si disconnette il ${date} se non usato`,
  revokeLabel: (name: string) => `Disconnetti ${name}`,
  revoke: "Disconnetti",
});
