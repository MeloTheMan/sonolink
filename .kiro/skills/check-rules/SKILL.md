---
name: check-rules
description: Quick reference of the Cameroonian Check card game rules as implemented in SonoLink Check Games (54 cards, 7, Joker, Ace, Jack, 2, doubling, CHECK call, variants) with the edge cases tests must cover. Use when writing or reviewing check-engine rules, bots or tests, or when judging a table on screen. The authoritative text is .kiro/specs/check-games/design.md section 3.3.
---

# Check rules: quick reference

Authoritative source: `.kiro/specs/check-games/design.md` §3.3 "Rule details". If this page and §3.3 ever
disagree, §3.3 wins; read it before changing `CheckRules`.

## Cards and setup

- 54 cards: codes 0..51 = suit `code / 13` (spades, hearts, diamonds, clubs), rank `code % 13 + 1` (1 Ace,
  11 Jack, 12 Queen, 13 King); 52 and 53 are Jokers. Shuffle: `shuffledDeck(seed)` with `SplitMix64`.
- Deal `handSize` (default 5) cards one at a time, seat 0 first. Flip a starter; while it is special
  (Ace, 2, 7, Jack, Joker) move it to the bottom of the draw pile and flip again. `activeSuit` = starter suit,
  seat 0 plays first.

## Card effects

| Card | Effect | Default variant |
|---|---|---|
| 7 | next player draws 2 per 7 (`pendingPenalty += 2k`) | `stacking`: may answer a penalty with 7 or Joker |
| Joker | draws 4 per Joker, `activeSuit = null` (anything goes next) | always playable as first card |
| Ace | skips k players (next = current + 1 + k, skipping out seats, wrapping) | with 2 players one Ace replays |
| Jack | command: player names the suit (`command` required) | `jackBlocks`: cancels a penalty then commands; `jackOnAnything` off |
| 2 | facing a penalty: cancels it (`pendingPenalty = 0`) | `twoBlocks` on |
| others | none; `activeSuit` = suit of the top card | |

## Legal plays

- **No penalty**: first card is a Joker, or matches `activeSuit`, or matches the top card's rank, or anything
  when `activeSuit == null`. While a Jack command is active, rank match does not apply (except Jack on Jack).
- **Facing a penalty**: only 7, Joker (stacking), 2 (twoBlocks), Jack (jackBlocks), regardless of suit, or `Draw`.
  Aces and plain cards are illegal.
- **Doubling** (`doubling` on): 1 to 4 cards, all the rank of the first card (two Jokers allowed). Effects add up
  (two 7s = +4, two Aces skip 2). Order matters only for the top card (last in the list) which sets the suit.
- **Draw**: with a penalty, draw it all (as many as available), penalty cleared; else draw 1. The turn passes;
  top card and `activeSuit` do not change (after a Joker penalty `activeSuit` stays null).

## CHECK, win, out

- If after a play the hand holds exactly 1 card and the player did not call CHECK (`check == false`), they draw 2.
- Hand empty after a play: that player wins at once; the effect of the last cards is not applied.
- A player who leaves (`Out`): marked out, hand to the bottom of the draw pile, pending penalty cleared, turn
  passes if it was theirs. One active player left = winner.
- Reshuffle when a draw finds the pile empty: discard minus its top card, shuffled with
  `SplitMix64(seed xor (reshuffles + 1) * 0x9E3779B97F4A7C15)`.
- Invariant: hands + draw pile + discard = 54 at every step.

## Edge cases every rules change must keep tested

1. Starter special card is moved to the bottom (repeat until plain).
2. 7 on a Joker penalty: penalty 4 + 2 = 6 and `activeSuit` becomes the 7's suit.
3. Jack facing a penalty: penalty cleared, then the command applies; command missing = illegal.
4. Ace with 2 players: the same player plays again; Ace skipping out seats wraps correctly.
5. Double Jokers = +8 and `activeSuit = null`; mixed ranks in one play are illegal.
6. Draw on an empty pile triggers a reshuffle; a pile too small for a penalty draws what exists.
7. Last card played as a 7: the player wins and nobody draws.
8. Forgotten CHECK leaving 1 card: +2; CHECK called when 2+ cards remain: ignored.
9. Each variant switched off changes only its own rule (`CheckRulesVariantsTest`).

Tests map: `CheckRulesBasicTest`, `CheckRulesSpecialsTest`, `CheckRulesDoublingTest`, `CheckRulesVariantsTest`,
`CheckCallTest`, `BotSimulationTest` (200 seeds × 2..6 players, legal moves only, 54-card invariant).
