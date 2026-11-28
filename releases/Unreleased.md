## Messages

- The "Sem conexão em tempo real" notice above the channel list has a button
  that tries to reconnect right away instead of waiting for the next
  automatic attempt.

## Fixes

- Real time comes back after the app spent a long time in the background. When
  the session had to be renewed while the server was limiting requests, the
  app gave up reconnecting until it was closed and opened again, and "Sem
  conexão em tempo real. Tentando reconectar…" stayed on the screen for good.
  Now it keeps trying, waiting a little longer after each failure, and stops
  only when the session has really ended.
- The conversation on the screen brings the messages you missed as soon as the
  app comes back to the front and again every time real time reconnects,
  instead of showing only what was stored on the phone until you opened
  another channel and came back. If that fails, the conversation says so and
  offers "Tentar reconectar".
- The session is renewed a few hours before it expires, on the first request
  the app makes from then on, and before anything else is sent when the app
  opens after it has already expired. Opening the app the next day no longer
  starts with every request being refused and repeated.
- The app paces its own requests to each server (a burst of 25, then 10 per
  second) so that opening it on a busy server no longer runs into the
  server's request limit, which left lists and messages not loading.
- A reconnection that happened while the app was still updating its lists is
  no longer missed: the channel list and the mention counts are read again
  after every reconnection, and a list update that fails for a passing reason
  is tried again by itself.
