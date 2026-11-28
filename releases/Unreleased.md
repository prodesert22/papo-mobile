## Notifications

- Push notifications now tell the server which app they belong to (the app's
  Firebase project), so a server that serves several Papo apps delivers each
  push to the right one. After updating, the app registers for push again once
  for each account; a server that does not have the push credential of this
  app's project will not send it any push.
