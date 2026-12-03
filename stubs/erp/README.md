# The stub ERP's data

A small fictional Bramble Hire Manager. Every name is invented. Each record is here to show one rule of the
connector. The statuses are what a run on 4 December 2026 gives.

## Machines

| Stock number | What it shows | Status |
|---|---|---|
| EX-0042 | Out with a customer on H-1001, and on an earlier closed hire H-0950: one machine, two contract items | ON_RENT |
| DU-0007 | Came back in October (H-1002). Its next hire, H-1009, is not confirmed yet, so it is left out | AVAILABLE |
| EX-0050 | In the yard, booked from 11 January 2027 (H-1003). The quotation Q-2001 for it is not a contract | RESERVED |
| TL-0011 | In the workshop. Its only hire, H-1004, was cancelled | IN_REPAIR |
| MX-0031 | Out with a customer (H-1005), and its collection is booked | PICK_UP_READY |
| RL-0005 | Out with a customer (H-1008), although its own state still says "in yard". The hires decide, not the state | ON_RENT |

## Hires

| Hire | Kind and state | What it shows |
|---|---|---|
| H-1001 | hire, confirmed | An open-ended rental: no returned date yet |
| H-1002 | hire, closed | A finished rental with a returned date and time |
| H-1003 | hire, confirmed | A rental that starts in the future |
| Q-2001 | quotation | Not a contract, so it adds nothing |
| H-1004 | hire, cancelled | Not a contract, so it adds nothing |
| H-1005 | hire, confirmed | A line with its collection booked |
| H-1008 | hire, confirmed | A line with a start date and no time of day: it starts at midnight |
| H-0950 | hire, closed | An earlier rental of a machine that is out again today |
| H-0907 | hire, closed | An old hire whose line has free text where the stock number should be. The line is skipped and logged |
| H-1009 | hire, unconfirmed | Booked, not confirmed by the customer: left out |

## Accounts

| Account | Type | What it shows |
|---|---|---|
| A-1001 | trade | Becomes customer type CONTRACTOR |
| A-1002 | private | Becomes customer type OTHER |
| A-1003 | trade, in EUR | A second currency for the rental rate |

Two customers on one machine at the same time is not in the stub: it is covered by the mapper's tests.
