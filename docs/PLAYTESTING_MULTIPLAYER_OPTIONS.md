# Bingo Family multiplayer play-test checklist

This checklist covers the Android-hosted LAN game flow and the browser clients.

## Connection and recovery

1. Start the Hearth relay and Bingo Family host app on the Android host.
2. Create a room and join from at least two other devices.
3. Confirm the connection badge reports **Connected** on each browser.
4. Briefly disable Wi-Fi on one player device, then re-enable it.
5. Confirm the browser reports **Reconnecting** / **Disconnected** while unavailable, then returns to **Connected** without a manual refresh.
6. Confirm the player remains in the room with the same private tickets and marks.
7. Repeat while the player browser is backgrounded, then return to it.

The browser retries event polling and requests a fresh authenticated snapshot when it returns to the foreground or detects an event-history gap. A dab request is not automatically replayed after a network error; the player can retry it after the connection returns.

## Starting a game

1. Join at least two players and mark both ready.
2. Start the game from the host dashboard.
3. Confirm every player switches to their tickets automatically without refreshing.
4. Repeat with one player briefly disconnected during the start event; confirm the player receives the active-game snapshot and private tickets after reconnecting.

## Multiple cards

1. Join with 1, 2, 3, and then more cards.
2. Confirm every card has its own distinct card identifier and a valid 3-row by 9-column 90-ball ticket.
3. Confirm card layouts can be arranged with configurable rows and columns.
4. Dab the same called number on one card and confirm it does not mark the same number on another card.
5. Confirm a player can only mark numbers that were called and appear on the selected card.

The current Android authority supports 1–12 cards per player. The browser layout is a local display preference and does not alter ticket structure.

## Rules and claims

1. Create a game with multiple winners enabled and another with it disabled.
2. Confirm players can submit Line, Two Lines, and Full House claims against a specific card.
3. Confirm an invalid claim is rejected by the host authority.
4. Confirm the host can accept or reject a pending claim.
5. Confirm an accepted claim continues the game when multiple winners are allowed and completes it when they are not.

## Called-number display

Try all three host-selected modes before starting:

- Rolling list.
- Recent-number grid.
- Full 1–90 grid, arranged by tens columns.

Confirm called numbers are reflected consistently on player and host screens.

## Highlighting

1. Start one game with called-number highlighting enabled and another with it disabled.
2. Confirm the host setting controls the visual highlight on player tickets.
3. Confirm manual dabs remain visible in either mode.

## Important test boundary

The project still needs physical-device validation across the intended Android, Fire OS/Silk, Chrome and iOS browser combinations. Passing automated CI does not replace those tests. The Android host currently keeps active sessions in memory, so stopping the host service or closing the room ends the session.
