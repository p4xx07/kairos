import { defineMessages } from "../i18n";

export default defineMessages({
  loadError: "Could not load signed-in devices",
  revokeError: "Could not sign out the device",
  heading: "Signed-in devices",
  intro: "Phones that signed in with the browser. Each one works like your own sign-in. A new password signs them all out.",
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
  none: "Nessun telefono ha effettuato l'accesso con il browser.",
  signedIn: (date: string) => `accesso il ${date}`,
  lastUsed: (date: string) => `ultimo uso ${date}`,
  neverUsed: "mai usato",
  expires: (date: string) => `si disconnette il ${date} se non usato`,
  revokeLabel: (name: string) => `Disconnetti ${name}`,
  revoke: "Disconnetti",
});
