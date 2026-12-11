---
name: financial-planning
description: "Personal financial planning: budgets, affordability checks and debt payoff plans from reconciled numbers."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [financial planning]
    category: finance
    related_skills: []
---

# financial-planning

## When to use

Personal financial planning: budgets, affordability checks and debt payoff plans from reconciled numbers.

## How Nova runs this

Runs on: her brain, shell for the maths and for a living plan she can rerun.

## Procedure

1. Reconcile first: income, balances, due dates and recurring bills from what the owner states or shows her; name anything unread rather than guessing it.
2. Build the plan as a sheet the owner can rerun (shell openpyxl).
3. Test affordability against the whole picture (existing commitments + the new one), not the sticker price.
4. For debt, order the payoff, show the date each debt dies and the interest saved; revisit when numbers change.

## The limit, named
There is no bank connection in this build (the Plaid connector was removed in vc94) — she plans from numbers the owner gives or confirms, and says so instead of implying a live bank read.