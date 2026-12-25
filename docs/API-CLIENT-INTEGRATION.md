# Calling the AR API from another application

For developers of an application that issues invoices into AR or reads from it over REST.
Every path under `/api` requires an access token. A request without one gets `401`.

## 1. Get credentials

An AR administrator registers the application in **Klien API** (`/admin/api-clients`) and hands over:

- `client_id`
- `client_secret` — shown once at registration. If it is lost, it is replaced; the old secret and
  every token issued under it stop working at that moment. The administrator can replace it, and so
  can the application's own developer: an account with the DEVELOPER role is bound to one client,
  logs in to the same site, and lands on a page (`/developer`) that shows the client id and replaces
  the secret.

One registration per application. Do not share credentials between applications: AR records every
call under the client that made it.

## 2. Get a token

OAuth 2.0 client credentials grant (RFC 6749 section 4.4).

```
POST /oauth2/token
Authorization: Basic base64(client_id:client_secret)
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials
```

```json
{ "access_token": "…", "token_type": "Bearer", "expires_in": 3600 }
```

`client_id` and `client_secret` may be sent as form fields in place of the Basic header.

| Status | `error` | Meaning |
|---|---|---|
| 400 | `invalid_request` | `grant_type` missing |
| 400 | `unsupported_grant_type` | anything other than `client_credentials` |
| 401 | `invalid_client` | unknown client, wrong secret, or client disabled |

## 3. Call the API

```
GET /api/invoices?q=…
Authorization: Bearer <access_token>
```

Keep the token until it expires (`expires_in`, in seconds) and request a new one then. There is no
refresh token. A `401` with `WWW-Authenticate: Bearer error="invalid_token"` means the token has
expired or was revoked: request a new token once and repeat the call. A second `401` means the
client was disabled or its secret replaced; stop and report it, do not loop.

A browser session of the admin UI does not open `/api`.

## 4. What AR records about the caller

- An invoice created with `POST /api/invoices` keeps the client as its source application. The
  admin UI shows it on the invoice.
- The audit log names the client as the actor of every change it makes.

## 5. Report that a payment was booked

When AR announces a payment and the application has booked it in its own records, the application
states so, with the id of its own transaction:

```
PUT /api/payments/{paymentReference}/upstream-booking
Authorization: Bearer <access_token>
Content-Type: application/json

{ "transactionId": "<id of the transaction in the calling application>" }
```

`paymentReference` is the bank reference AR sent with the payment.

| Status | Meaning |
|---|---|
| 204 | Recorded. Repeating the same request is safe and changes nothing. |
| 400 | `transactionId` missing or longer than 100 characters |
| 404 | AR has no payment with that reference |
| 409 | The payment is already booked under another transaction id, or by another client |

The payment page in AR then shows the application, the transaction id and the time. A payment that
an external check had flagged as missing upstream is closed by this call.

Call it after the booking is committed, and repeat it until it returns 204: the request is
idempotent, so a retry after a timeout is safe.
