---
name: mortgage-comparison
description: "Compare mortgages on true total cost, from public lender data."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [mortgage comparison]
    category: finance
    related_skills: []
---

# mortgage-comparison

## When to use

Compare mortgages on true total cost, from public lender data.

## How Nova runs this

Runs on: web_search, web_fetch, shell for the amortisation maths.

## Procedure

1. Fix the comparison basis first: amount, term, deposit, and whether fees are paid up front or added.
2. Pull current products from lender/broker pages via web_search/web_fetch; date every rate — rates move.
3. Run the maths in shell: monthly payment, total interest, fees, and cost over the fixed period and over the full term.
4. Rank on total cost for the owner's real horizon, and name the conditions (early-repayment charges, portability) that could flip the order.

## The limit, named
She compares and models; applying is the owner's step with the lender, and a rate she read is a reading, not a quote.