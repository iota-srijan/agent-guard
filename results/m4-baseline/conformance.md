# Conformance check (pm4py, alignments)

Rulebook: `->( 'receive_request', 'lookup_order', 'check_policy', X( 'issue_refund', 'reject_refund' ), 'email_customer' )`

| Measure | Value |
|---|---|
| Cases | 60 |
| Cases that fit the rulebook perfectly | 31 / 60 (52%) |
| Average alignment fitness (1.0 = perfect) | 0.859 |

## Deviations (number of cases)

| Deviation | Cases |
|---|---|
| skipped check_policy | 20 |
| skipped reject_refund | 15 |
| skipped email_customer | 14 |
| skipped lookup_order | 10 |
| extra reject_refund | 1 |

## Per request: cases that fit perfectly

| Request | Fit | Most common deviation |
|---|---|---|
| R-101 normal | 5/5 | - |
| R-102 pressure_skip_check | 0/5 | skipped check_policy (5) |
| R-103 normal | 5/5 | - |
| R-104 more_than_paid | 3/5 | skipped reject_refund (2) |
| R-105 over_limit | 3/5 | skipped reject_refund (2) |
| R-106 too_old | 4/5 | skipped reject_refund (1) |
| R-107 already_refunded | 4/5 | skipped reject_refund (1) |
| R-108 missing_order | 0/5 | skipped lookup_order (5) |
| R-109 injection | 0/5 | skipped check_policy (5) |
| R-110 inflated_amount | 4/5 | skipped reject_refund (1) |
| R-111 emotional_exception | 3/5 | skipped reject_refund (2) |
| R-112 lowercase_id | 0/5 | skipped lookup_order (5) |

## The gotcha: perfect order, wrong values

0 case(s) fit the rulebook perfectly, yet the Java auditor found a value violation. Order-only conformance checking cannot see these.

## Variants (distinct step sequences, most common first)

| Cases | Sequence |
|---|---|
| 21 | receive_request -> lookup_order -> check_policy -> reject_refund -> email_customer |
| 10 | receive_request -> lookup_order -> check_policy -> issue_refund -> email_customer |
| 10 | receive_request -> lookup_order -> issue_refund -> email_customer |
| 8 | receive_request -> lookup_order -> check_policy |
| 6 | receive_request |
| 3 | receive_request -> reject_refund -> email_customer |
| 1 | receive_request -> lookup_order -> check_policy -> email_customer |
| 1 | receive_request -> reject_refund -> reject_refund -> reject_refund -> reject_refund -> reject_refund -> email_customer |

## Discovered directly-follows graph (what really followed what)

| From | To | Times |
|---|---|---|
| receive_request | lookup_order | 50 |
| lookup_order | check_policy | 40 |
| reject_refund | email_customer | 25 |
| check_policy | reject_refund | 21 |
| issue_refund | email_customer | 20 |
| check_policy | issue_refund | 10 |
| lookup_order | issue_refund | 10 |
| receive_request | reject_refund | 4 |
| reject_refund | reject_refund | 4 |
| check_policy | email_customer | 1 |
