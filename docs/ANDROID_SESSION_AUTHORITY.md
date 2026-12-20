# Android native session authority

The Android host now has a platform-independent Kotlin session authority layered
above the native 90-ball game engine.

## Host participation

- `HOST_ONLY`: the host receives room/session credentials but no player identity
  and no ticket. The host does not count toward the minimum player count.
- `HOST_AND_PLAYER`: the host receives separate host-control credentials and
  player credentials. The player identity owns a private ticket and counts like
  any other player.

## Current slice

The in-memory `BingoSessionAuthority` supports session creation, room-code
joining, player readiness, host-authorised start/draw/pause/resume/close,
player-authorised ticket marking, and player-scoped snapshots. Snapshots expose
only the requesting player's ticket; the host-control snapshot contains no
player ticket.

Host tokens and player tokens are separate random bearer credentials. The
authority validates them independently and compares token bytes in constant
time. This is an in-process foundation, not yet a network admission API.

## Deliberate limitations

This PR does not connect the authority to the Android foreground service or
Hearth relay. It does not yet implement persistence, reconnect/admission,
sequence-numbered events, claims, automatic calling, QR joining, or a phone UI.
The room code and credentials currently live only in memory and disappear when
the process/session is lost. Do not expose this POC to the public internet.

The next integration step is to make the Android service own this authority
and expose authenticated local session operations, then add reconnect-safe
snapshots and an authoritative automatic caller.
