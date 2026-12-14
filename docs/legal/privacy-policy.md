# {{NAME}} Privacy Policy (DRAFT)

> Not published. The live text is the shorter `/privacy` page (`apps/relay/src/pages/legal.ts`).
> DRAFT for lawyer review. Not legal advice. Based on the relay code as of 2026-12-14
> (`apps/relay/migrations/`, KV OAuth storage, Workers logs). Update with each schema change.

Last updated: {{DATE}}. Contact: {{CONTACT_EMAIL}}.

## 1. What {{NAME}} is
{{NAME}} lets an AI assistant you choose (for example Claude, ChatGPT or Gemini) operate your Android TV. It has
two parts: an app you sideload onto your TV, and a relay service we run on Cloudflare that connects your AI
assistant to your TV.

## 2. What we store
| Data | Why | Kept |
|---|---|---|
| Display name you enter | Label your account on the TV and pages | Until you delete your account |
| Passkey public key, credential id, counter, transports, device type, backup flag, timestamps | Sign you in. We never receive your biometrics or private key | Until deleted |
| Session ids (stored only as a hash) | Keep you signed in | 30 days or sign-out |
| Pending sign-in challenges | Complete a passkey ceremony | Valid 5 minutes, then removed by a daily clean-up |
| TV id, TV name, model, app/contract version, last-seen time; TV secret (hash only) | Link and reach your TV | Until you unlink the TV |
| Pairing requests (code, TV model, hashed device code) | Link a new TV | Valid 10 minutes, then removed by a daily clean-up |
| Rate-limit counters (keyed by IP address or account id), including the number of relay calls in your current day on the free plan | Prevent abuse, apply the free plan's daily limit | Count for up to 24 hours, then removed by a daily clean-up |
| Plan: the date your Pro ends, if you have or had Pro | Apply your plan | Until you delete your account |
| Coupon redemptions (which coupon, when, your account id) | Apply a coupon once per account and count its uses | Kept; your account id is removed when you delete your account |
| Subscription, if you buy one: PayPal's subscription id, plan, status, date paid until. Never card or bank details, which only PayPal gets | Apply your plan, let you cancel | Until you delete your account. If a payment arrives afterwards, its subscription id is in the service logs |
| IR remotes, if you link a Tuya (Smart Life) project: its Access ID, data center and Access Secret (the secret encrypted) | Send your IR commands through Tuya | Until you unlink it or delete your account |
| OAuth records for connected AI apps (app name, host and redirect address, connection date, hashed tokens, your account id) | Let your AI app reach your TVs, list it on your account page | Until you disconnect the app, or 90 days after it last renewed its access. Access tokens last 1 hour |
| AI app registrations (name, redirect address; not linked to your account) | Let an AI app identify itself | Up to 90 days after last use |
| Service logs (Cloudflare Workers observability): request URL and metadata, IP address, tool name, TV id, duration, result code | Operate, debug, secure the service | {{LOG_RETENTION}} |
| Visits to public pages (Cloudflare Web Analytics): page address, referring site, browser, country, loading times. No cookies. Not on account, pairing or AI app approval pages | See how many people visit and from where | {{ANALYTICS_RETENTION}} |

We do NOT store the content that flows through the relay: screen text, screenshots, the text you ask the AI to
type, links, or tool results. They pass through memory only, to deliver them between your AI app and your TV.

## 3. What flows through the relay
When your AI app uses {{NAME}}, the relay carries: tool calls (keys pressed, apps launched, text to type, links
to open) and the TV's answers, which can include text on your TV screen, app names, what is playing, and
screenshots. Screens may show personal information (account names, messages, viewing history). This content is
also sent to, and handled under the policy of, the AI provider you connected. We do not control what that
provider keeps.

## 4. The TV app
The app runs on your TV. With your permission it uses an Android accessibility service to read the screen and
press buttons, and optionally Android Debug Bridge (ADB) for deeper control. It stores locally: an access token
for your home network, and (if linked) the relay credentials, encrypted with the Android Keystore. Screen data is
read on demand when your AI asks and is not stored by the app.

## 5. How we use data
Only to provide, secure and improve the service. No selling, no advertising, no training of AI models on your data.

## 6. Who we share with
- Cloudflare (hosting, database, logs, visit counts) as our processor.
- The AI provider you connect, by your choice.
- PayPal, if you subscribe: it takes the payment under its own policy and receives your account id with the order.
- Tuya, if you link an IR hub: the relay sends your IR commands to Tuya's cloud with your project's keys.
- Authorities when legally required.

## 7. Your choices and rights
- Unlink a TV, or sign out (this browser or everywhere), on the account page; unlink from the TV app.
- Disconnect an AI app on the account page. It can take about a minute to take effect everywhere. "Sign out
  everywhere" disconnects all AI apps.
- Delete your account with "Delete account" on the account page (you may have to sign in again first). We delete your
  account, passkeys, sessions, TV links and AI app connections immediately; copies can remain readable in Cloudflare's
  caches for about a minute. A coupon you redeemed stays counted as used, without your account id. Rate-limit counters and logs expire on their own schedule.
- Access, correction, portability and objection rights where your law provides them (GDPR, UK GDPR, CCPA):
  contact {{CONTACT_EMAIL}}.

## 8. Security
Secrets are stored only as hashes; traffic uses HTTPS; sign-in uses passkeys. No system is perfectly secure.

## 9. Children
Not for children under {{13/16}}. Do not create an account for a child.

## 10. International transfers
Cloudflare processes data globally. {{Transfer mechanism, e.g. SCCs, for lawyer to complete.}}

## 11. Changes
We will post changes here and update the date; material changes will be announced {{how}}.

## Open questions for counsel
- Controller identity, address, EU/UK representative.
- Legal basis per purpose (contract, legitimate interest).
- Log retention period and whether IPs in rate limits need disclosure as personal data.
- Whether screen content passing transiently through the relay needs separate disclosure/consent.
