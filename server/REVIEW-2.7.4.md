# Sync backend review for 2.7.4

This is an offline review of public, historical source, not a report on today's production schema. We did not access the live D1 database, change schemas, delete real accounts, or deploy a Worker. The clients retain `partner-journal-v4`, the existing contact wire format, and legacy backup compatibility.

| Archived evidence | Before a deployment |
| --- | --- |
| The account archive's `eraseAccount` deletes from shared tables. Its bundled migrations do not define the later contact tables. Live cascades for chat, receipts, location and rate rows therefore cannot be confirmed from this archive. | On an isolated staging copy, enumerate actual foreign keys and test an authenticated synthetic account that has chat, seen, live location and rate rows. If needed, perform scoped child-to-parent cleanup in the same authorized transaction and prove the second account stays intact. |
| The contact snapshot caps a pair at 10,000 messages; a full chat returns `chat_full` for new messages. Clients now handle the terminal state, but no retention policy was deployed. | Plan a capacity warning and an explicit retention/archival policy. Retain monotonic cursors and existing duplicate-send semantics; do not silently purge encrypted chats. |
| The 2.4.2 archived web account-deletion form invokes the old recovery-key endpoint. The native password flow is separate. | Validate live path parity before updating the hosted form; stage an ID/password option through the authorized v5 flow, keep confirmation and old recovery compatibility, then validate current legal copy (including noscript). |
| Historical JSON media-type checks are strict. | Verify both staging workers accept the intended JSON media type and parameters after case/whitespace normalization without relaxing body size or authorization checks. |
| Android's on-demand historical exchange request contacts `data-api.ecb.europa.eu`. | Hosted policies should disclose the query's currency/date range and that the amount, diary content and account ID are not included in the ECB request. This review has not changed the hosted privacy policy. |
| Archived `journal.mjs` uses `pageSize = 3`; existing v4 clients enforce that page shape. | Keep v4 at three rows; a future larger size requires explicit separate version negotiation. |
