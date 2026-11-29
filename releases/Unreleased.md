## Fixes

- Turning the phone sideways in a conversation no longer opens the member
  list by itself. The list also keeps its intended width of at most 320 dp,
  instead of covering most of the screen in landscape.
- Push notifications come back by themselves when the server loses or turns
  off the phone's registration: the app now renews it about twice a day when
  it starts, and once right after this update. Before, it registered once and
  push with the app closed stayed off until Android changed the phone's push
  token.
- Reading a conversation now clears its older push notifications from the
  shade, not only the one you tapped. It needs a server that tags each push
  with its conversation; on older servers nothing changes.
