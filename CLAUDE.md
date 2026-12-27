# CLAUDE.md — account-receivable

Generic Accounts Receivable subledger. Read this before changing code.

## What this is

An operational receivables subledger: tracks what is owed and by whom, and collects via a payment
gateway. It is **not** a GL, **not** a payment gateway, **not** a billing/academic system — it is
the operational layer in front of whatever book of record the organization uses.

Sibling product: [`../payment-gateway`](../payment-gateway) (the collection rail). AR is a consumer
of it. Mirror its conventions (stack, fail-loud config, governance, test approach).

## Stack

Spring Boot 4 · Java 25 · PostgreSQL 18 + Flyway · Thymeleaf + HTMX + Tailwind (admin UI). Namespace
`com.artivisi.accountreceivable`. Tests: RestAssured + Testcontainers + Playwright, functional-first.

## Domain model

- `Debtor` — the party that owes (customer/payer). Master data: code, name, contacts. No academic
  fields in the engine.
- `InvoiceType` — receivable category (code + name; reporting/routing dimension).
- `Invoice` — the receivable: debtor + type + `issueDate` + `dueDate` + `amount` + `outstanding` +
  `paymentStatus` (`OPEN` | `PARTIALLY_PAID` | `PAID` | `WRITTEN_OFF`). Has `InvoiceLine`s.
  **Overdue is derived** (`dueDate < today AND outstanding > 0`), not a stored status — an invoice
  can be partially-paid *and* overdue at once. Write-off is full-invoice only (a `paymentStatus`
  flip), not a partial-amount document.
- `InvoiceLine` — line items (description, qty, unit amount). Sum = invoice amount.
- `PaymentSchedule` / `Installment` — for installment receivables: ordered installments with
  due dates and amounts. One invoice → many installments.
- `CashApplication` — applies a received payment to one or more invoices/installments. Idempotent
  on the gateway payment reference.
- `DunningRun`, `ReconciliationRun`.

Amounts on an issued invoice are immutable; corrections are credit notes / adjustments, never edits.

## Subledger ↔ GL boundary

AR owns per-debtor receivable **detail**; the organization's GL owns the **A/R control account**.
**AR does not post to any GL.** Every GL is organization-specific (SaaS, desktop, spreadsheets,
homemade), so journal export is the job of a thin per-organization batch bridge OUTSIDE this
product. AR's source tables are the feed: they are immutable or append-only (invoice issues,
cash applications, credit notes, reversal rows), so a bridge can derive any journal representation
incrementally by timestamp, at the summarization level the target GL wants. The bridge owns its
own posted-state; reconcile AR outstanding total ↔ GL A/R control balance there.

## Collection integration (consume the payment-gateway)

AR is a **Consumer** of the gateway (it holds a client id/secret + a webhook endpoint).

- To collect: open a `Charge` via the gateway Consumer API — one **CLOSED** charge per invoice
  (single-payment) or one **CLOSED** charge per installment, so the webhook maps back to its target
  by `consumerReference` (= the invoice/installment id) with no amount-guessing.
- **AR never computes VA numbers** (decided 2026-09-19, issue #1). Prefix, digit length, segment
  widths and the interbank prefix are bank facts that live on the gateway's escrow; copying them
  into AR config is what made AR single-bank. AR sends bank-agnostic inputs — `payerKey` = debtor
  code, `slotKey` = the invoice type's `vaCode` (the `invoice_type_va_code` mapping stays here,
  because the gateway must not learn AR's vocabulary) — and stores the `vaNumber` +
  `interbankVaNumber` the gateway returns, with the keys, on the `charge` row. Anything that needs
  "the number" before the gateway call asks the keys instead
  (`findByPayerKeyAndSlotKeyAndStatusIn`). `VaKeySupplier` is the override point;
  `InvoiceTypeVaKeySupplier` is the default. Gateway refusals are read by `code`, never by wording
  (`GatewayProblem`): `KEY_UNENCODABLE` on `payerKey` becomes `DEBTOR_CODE_UNENCODABLE` for the
  sender; anything else is ours and lands in `contract_failure`.
- Gateway charge types `INSTALLMENT` (accumulates to a target) / `OPEN` (deposits) are
  reserved for later deposit-style flows; v1 uses `CLOSED` only. Pay-via-any-bank is the gateway's
  concern.
- On the gateway's payment webhook → **cash application**: idempotent on the gateway payment
  reference; allocate to the target invoice/installment; update `outstanding` + `status`.
  Partial/over/under-payment handled explicitly (fail loud on ambiguous). Idempotency is
  concurrency-safe: a duplicate delivery that races the check-then-insert and trips the unique
  reference constraint is caught and returns the existing application (200), not 500 — the payment
  still applies exactly once (the constraint guarantees it).
- **Webhook order.** The gateway numbers a charge's events (`sequence`, from 1) and delivers them in
  order, except that a delivery which failed for good is replayed after the ones that followed it.
  So money and status are treated differently: a late event's **money is always applied** (two
  payments on one charge are independent), its **`chargeStatus` only when its sequence is above**
  `charge.last_event_sequence` (`Charge.takesStatusFrom`). `sequence`, `occurredAt` and
  `activeVaCount` are null when not stated — never substitute a value.
- **A 2xx to `PAYMENT_REVERSED` means the money will never be counted.** A reversal for a payment AR
  has not booked stores that payment's `CashApplication` already `REVERSED`, so the idempotency
  lookup stops the late original; a parked (UNAPPLIED) payment is taken out of the queue. A reversal
  also sets the charge mirror from the event. When it reports the charge collecting with
  `activeVaCount` 0 — its number was reissued while it stood paid — AR cancels that charge at the
  gateway and decides from its own rows: a plan is re-synced, a target with another live charge
  needs nothing, and anything else is marked superseded and waits for the number
  (`followGatewayAfterReversal`). It never takes the number back from the newer bill.
- **`409 CONCURRENT_CHANGE`** on cancel / reprice / extend means nothing was written and the request
  should be repeated. `GatewayConsumerClient` repeats it; the cancellation outbox does not count it
  as an attempt, so it can never end in FAILED because of a race.
- **A gateway payment is never refused for the state of its bill.** The bank has the money whatever
  AR thinks of the target, and a non-2xx only makes the gateway retry and give up — the payment
  then exists nowhere here. A target that is `CANCELLED`, `WRITTEN_OFF` or `PAID` parks the payment
  `UNAPPLIED` with the reason, as an over-payment and an unknown charge do. Parking still mirrors
  the charge: status from the event, amount added to `cumulativePaid` (a reversal subtracts it).
  Only a bad signature or a malformed body is refused.
- **Parked money leaves through a person** (`UnappliedCashService`, screen
  `/admin/cash-applications/{id}`): allocated to open invoices of the same debtor — each gets
  `payment.received` for its own share and its VA cancelled or repriced — or marked refunded with
  the transfer's reference. A remainder stays held (`PARTIALLY_APPLIED`); a refund always takes all
  of it. A payment with no charge needs its debtor, VA and bank stated first. The right is the
  `RESOLVE_UNAPPLIED_CASH` permission, granted per user like every other; the bootstrap admin does not
  hold it. Nothing
  allocates by itself.
- **VA-number reuse / supersede.** A VA number points to at most one payable bill. If a new charge
  targets a number the gateway still holds active (`409 VA_NUMBER_BUSY`), AR treats the new bill as
  superseding the old: it cancels the charge the refusal names (`heldByConsumerReference`), then
  creates the new CLOSED charge. A number held by another consumer is never superseded. This supports upstreams that reuse one VA number across successive single bills (a legacy
  way of doing installments, with no installment model). AR's own installment flow uses real
  `INSTALLMENT` semantics (one charge, many payments) and does not reuse numbers, so the path is inert.
- `consumerReference` on the gateway `Charge` carries this app's invoice/installment id for matching.

## Admin UI users

`app_user`, form login. **No roles: each user holds permissions directly** (`Permission`,
`app_user_permission`), and the permission names are the session's authorities. A deployment has a
handful of users, so a role was a named bundle with exceptions beside it. Reading is
VIEW_RECEIVABLES (every GET under `/admin`); each POST belongs to one permission in `SecurityConfig`,
and what is not listed there belongs to MANAGE_RECEIVABLES. `OperatorService` keeps three rules:
an action on the receivables pages needs VIEW_RECEIVABLES, API_CLIENT_CREDENTIALS goes with exactly
one API client (`app_user.id_api_client`; the client is read off the logged-in user, never from the
request), and the last enabled holder of MANAGE_USERS keeps it. A change applies at the user's next
login. `/` sends each user to the first page it may open. Users are managed at `/admin/operators`
(list, `/new`, one page per user). A new permission needs the enum constant, the check constraint in
a migration, and its rule in `SecurityConfig`. A user with an email address resets a
forgotten password through a mailed link (`PasswordResetService`, `/forgot-password`); the address is
optional in the table and required on the create form. This is the only mail AR sends itself, over
SMTP — debtor notifications stay with the deployment's hub. Do not turn the mail health indicator
on: the deploy gates on health.

## API clients

`/api/**` takes a Bearer token of a registered client and nothing else; a logged-in admin session is
refused there, because the API has no CSRF protection. Clients are registered by a user with MANAGE_API_CLIENTS at
`/admin/api-clients` and exchange id + secret at `POST /oauth2/token` (client credentials grant).

- Tokens are opaque and stored as SHA-256, the secret as BCrypt and shown once. No signing key
  exists, so none has to be deployed; disabling a client or rotating its secret ends its tokens at
  once (`ApiClientService`).
- The client is the audit actor of its calls and the `sourceClient` of an invoice it issues.
- **Every audit row names its channel** (`audit_event.channel`: UI, API, KAFKA, WEBHOOK, INTERNAL)
  beside the actor: the user, the API client, or the producer a Kafka command names for itself;
  `system` where nobody is named. `AuditService` reads it off the request; the contract handler
  marks its thread with `AuditOrigin`. Rows from before V25 have no channel and are not backfilled.
- **The source application of a bill is read off its type** (`invoice_type.id_source_client`, set on
  the Tipe Faktur form), and it is an API client record, so an application exists once. The client
  that made the call is a different fact: bills that arrive through an intermediary all carry the
  intermediary as caller. The invoice page shows both.
- An upstream application reports its own booking of a payment with
  `PUT /api/payments/{reference}/upstream-booking` (`UpstreamBookingService`); that closes a
  missing-upstream flag with the transaction id as evidence.
- `/actuator/**` and `/oauth2/token` are open in the application. A deployment keeps `/actuator` off
  its public site at the reverse proxy.
- Developer-facing description: `docs/API-CLIENT-INTEGRATION.md`.

## Settled without money: credit notes

A scholarship, a discount and a mispriced bill all end with the payer owing less, and none of them is
a payment. Recording them as one invents cash that no bank will ever settle, which is exactly what
reconciliation then cannot match. They are credit notes: the invoice keeps its amount, the credit note
carries the reduction, and the two together still show what was billed and why it was not collected.

- `reasonCode` is required — `SCHOLARSHIP` (someone else settles a real debt), `DISCOUNT` (the price
  changed) or `CORRECTION` (the bill was wrong). A scholarship also needs `reference`, the decision it
  rests on; an award nobody can trace to a decree is indistinguishable from a mistake.
- **The gateway must follow.** `CollectionService.issueCreditNote` cancels the charge when nothing is
  left owing and reprices it when something is, because a settled bill whose VA still asks for money
  gets paid a second time. Never call `CreditNoteService` directly.
- On a plan the credit lands on the **last unpaid instalment** and walks backwards, so the legs the
  payer has already been told about keep their figures — the same rule `amendAmount` follows.
- Reports of money collected read **cash applications**, never invoice status: a fully credited
  invoice is PAID and carries no cash.
- Where the decision comes from is the upstream app's business: a discount is a price correction
  (`invoice.amended`), a scholarship is a credit. Ask which one it is — an institution that advertises
  a discount as a "scholarship" will send the word, not the meaning.
- An upstream app issues one over the contract as `invoice.credited`, answered by the event of the
  same name. The event carries `invoiceAmount` (unchanged) beside `outstanding`, because after a
  partial credit `invoiceStatus` reads `PARTIALLY_PAID` although no cash arrived — the status is
  about what is still owed.

## Governance

Generic ArtiVisi product. The **engine code** carries no client names, credentials, endpoints, or
sample data; neutral domain naming throughout. A deployment (e.g. a campus) is onboarded via a
**thin adapter/config layer** outside the engine core:

- where receivables originate (academic / registration / sales feeds)
- fee/term policy, running-number schemes
- notification templates + channels (e.g. an external email/SMS service)
- deployment-specific report dimensions (faculty/program → grouping tags)
- **branding** — logo + palette applied at runtime by shadowing `/img/logo.svg` + `/css/branding.css`
  from an external static location (`spring.web.resources.static-locations`, listed before
  `classpath:/static/`); the engine ships neutral defaults. See `docs/UI.md`.

If a requirement is deployment-specific, it belongs in that layer, not the engine core. This is the
mistake the predecessors made (billing coupled to bank rails / GL); do not repeat it.

**Fixtures and examples are invented, and the repository is public.** Test data, javadoc and
comment examples, migration comments and commit messages never carry a real debtor's name, phone,
id or VA number, a real bill number, an operator's bank-assigned prefix, or production figures.
Every leak this repository has had came through one of those — a phone column's example in a
migration, a captured hub payload used as a test fixture, a regression's real debtor code in
javadoc, reconciliation totals in commit messages. A third party's name in a fixture is PII
whatever the repository's visibility. An applied migration is immutable, comments included: editing
one needs a checksum repair on every deployment that has applied it.

**This repo doubles as a portfolio/showcase.** A real deployment's branding overlay is committed
under `deploy/<name>/` (e.g. `deploy/tazkia/` — Tazkia blue/orange + emblem) as an advertised demo.
Those `deploy/*` overlays are **intentional** and are NOT wired into the engine build (they apply via
the runtime static-locations shadow); the engine itself stays deployment-neutral. Do not remove them
as governance violations.

## Prior art to mine (read before building; all carry coupling to strip)

- A 2019 AR application (Java 8) — **cleanest AR domain model** (debtor / invoice / invoice_type /
  schedule / payment_schedule, with installment scheduling). Used as the schema blueprint.
- `~/workspace/produk/invoice-management` — invoicing with **line items** (`Invoice` +
  `InvoiceDetail`), `Customer` master, `InvoiceType`, running number. Bundled with VA/bank payment
  (strip that — it is the gateway's job now).
- A legacy production billing application — the source of the ported **features**: bulk
  receivable upload (CSV), email/SMS dunning, recap/aging reports. Its Kafka VA fan-out was dropped.
- `~/workspace/produk/aplikasi-akunting` — a GL (`Journal`, `JournalTemplate`, `Account`, chart of
  accounts), reference only. **AR no longer posts to any GL** (removed 2026-07; journal export is an
  external per-organization bridge — see Subledger ↔ GL boundary), so this is not an integration
  target. Its `StudentReceivables` stub is the kind of per-debtor detail AR now owns.
- `~/workspace/produk/payment-gateway` — the **collection rail** (sibling product). Consume its
  Consumer API + webhooks; mirror its stack, fail-loud config, Testcontainers/Playwright approach,
  and `@SnapSpec`-style traceability if a spec applies.

## Principles

- **Fail loud, no fallbacks.** Missing/invalid config errors explicitly; no default debtor, no
  silent default amounts.
- **Money is never lost.** Cash application is idempotent on the gateway payment reference; outbound
  side-effects (charge cancellation, notification publish) use a transactional outbox that retries,
  never drops.
- **A broker outage costs the command stream, not the application.** The contract listeners start
  from `ContractListenerStarter`, which retries, so AR boots and serves payment webhooks with Kafka
  unreachable. It used to abort the context instead: on 2026-09-29 a dead nameserver took AR down for
  18 minutes and the rollback failed the same way, because a deploy during a broker fault had no way
  back. Do not make broker reachability a health indicator — the deploy gates on health, so that
  reinstates the outage.
- **Issued amounts are immutable.** Adjust via credit notes, not edits.
- **Never log secrets.**

## Build sequence

0. **Scaffold** — SB4/Java25, PostgreSQL+Flyway, debtor + invoice-type registries, fail-loud config.
1. **AR core** — debtor, invoice + lines, invoice types, installment schedules; receivable
   lifecycle (issue / partial / pay / overdue / write-off); aging.
2. **Collection** — gateway Consumer client: open Charge per invoice/installment; webhook receiver
   → idempotent cash application → status update.
3. **~~GL posting~~** — *removed 2026-07.* AR does not post to a GL; journal export is an external
   per-organization bridge (see Subledger ↔ GL boundary). Credit notes / adjustments remain in AR.
4. **Dunning + reporting** — reminder framework (channels pluggable), statements, aging/recap reports.
5. **Admin UI** — debtor/invoice management, receivable browse, aging dashboard, audit. Dark sidebar
   rail + light content; runtime deployment branding hook (see `docs/UI.md`).
