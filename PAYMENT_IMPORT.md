# Share to Owe · Backend contract

Both routes require the existing bearer access token and JSON. The device performs OCR.
Only submit a draft after the user checks that the money moved, the direction is from
their perspective, and the selected Owe account is correct. A receipt can be forwarded
or edited. The server cannot independently verify a bank transfer.

## 1. Prepare a draft

| Field | Source and handling |
| --- | --- |
| otherUserId | Required. Use an accepted Owe connection UUID. Suggest a connection locally using the receipt name or phone and existing contact matches. Ask the user to choose if ambiguous. |
| amount | Required. Positive decimal in major units with at most two fractional digits. Strip grouping separators and currency symbols. |
| currency | Required. Three letters, e.g. INR. |
| direction | Required. SENT or RECEIVED from the logged-in user's perspective. Ask if unclear. |
| paymentStatus | Required. Only SUCCESS is accepted. Never assume success because a screenshot exists. |
| paymentReference | Optional string. Use the same bank/UPI reference on both sides. Preserve leading zeros. Spaces and hyphens are removed and letters uppercased. Use 6–64 alphanumeric characters after normalization. Omit uncertain, masked or app-specific IDs. |
| paymentDate | Optional ISO date YYYY-MM-DD. Future dates are rejected using India time. This is separate from Owe's creation timestamp. |
| importSource | SCREENSHOT (default) or SHARED_RECEIPT. Set from the import channel. |
| incognito | Optional. Omit to consider both shared and private obligations. Explicit true restricts to private and false restricts to shared. A new loan defaults to shared. |

Keep the image, full OCR text, names, phone numbers, bank details, UPI addresses and
QR contents out of both API bodies. Do not log request bodies. The normalized reference
is stored for duplicate detection and excluded from the transaction response.

## 2. Preview

POST /api/transactions/import/preview

```json
{
  "otherUserId": "2db11764-afb5-4b78-871a-08462cae1393",
  "amount": "250.00",
  "currency": "INR",
  "direction": "SENT",
  "paymentStatus": "SUCCESS",
  "paymentReference": "012345678901",
  "paymentDate": "2026-12-20",
  "importSource": "SCREENSHOT"
}
```

The response contains action, options, possibleDuplicates, canSubmit and previewId.
Preview creates no transaction or notification. Always display the selected friend,
amount, action and privacy setting for review.

- LEND or BORROW can represent a new loan or a matching open borrowing request.
  If options[0].requestId is present, show the existing request. It will be updated in place.
- SELECT_REQUEST means multiple open requests match the payer, recipient, amount,
  currency and selected visibility. Send the chosen requestId in a fresh preview.
- REPAYMENT and RECEIVED_REPAYMENT use the current eligible settlement or private loan.
  Shared payments include indirect obligations. A private option carries its loanId.
- SELECT_REPAYMENT requires a new preview with the chosen loanId for private
  repayment or incognito=false for the shared settlement. Never send both IDs.
- EXCESS returns the eligible limit and excess for the selected obligation.
  Automatic splitting is unavailable. Do not silently truncate the amount.
- PENDING_REPAYMENT means a prior report is awaiting confirmation and no further
  eligible repayment is available. Review that report first.
- DUPLICATE blocks a previously recorded normalized reference, including on the
  other party's account. No other user's transaction details are disclosed.
- possibleDuplicates lists transaction IDs with the same parties, direction, currency
  and amount when either reference is missing. When a date is supplied it must match
  the payment date or, for undated entries, the Owe creation date in India.
  Show these records before allowing a distinct payment. If this is the same
  transaction, open the existing entry and do not import again.

## 3. Submit and confirm

POST /api/transactions/import with the same draft and any selection fields, plus
the returned previewId. Submit only when canSubmit is true. If possibleDuplicates
is nonempty, require explicit review and add acknowledgeDuplicate=true only for a
distinct payment. Re-preview after edits. HTTP 409 means refresh the preview and
review the change. Never automatically retry a changed classification.

HTTP 200 returns the transaction in REPORTED_PAID. Use confirmationUserId to show
confirm/dispute actions. For RECEIVED imports the payer responds, for SENT imports
the recipient responds. Use POST /api/transactions/{id}/confirm or /dispute.
Pending repayments reserve capacity. Only confirmation changes the net balance.
Older clients that assume only recipients can confirm will need a UI update.

## Deployment and checks

The existing Hibernate schema update adds nullable fields on money_transaction and
a unique payment_reference constraint. If using managed migrations, add the columns
before rollout. This feature has no new environment variables.

Run from the backend directory:

```sh
./mvnw -Dspring.profiles.active=h2 -Dtest=PaymentImportApiTests,ConcurrentPaymentImportTests,TransactionApiTests test
./mvnw -Dspring.profiles.active=h2 test
```

Use a clean test environment without production datasource overrides.
