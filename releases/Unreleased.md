- Opening a large image in full screen now shows its preview at once, while the
  full image downloads in the background, instead of a spinner until the whole
  file arrived. Measured on a phone, a 10 MB image took about 9 seconds before
  anything showed.
- A large image that the server left without a thumbnail appeared in the
  conversation only as a frame with an icon. Once you open it in full screen,
  the app now makes a thumbnail from it, keeps it in its encrypted cache and
  shows it in the conversation from then on. Large images never opened still
  show the frame, so the app does not download big files you did not ask for.
- Images in the conversation show a loading indicator while they arrive,
  instead of an empty frame. An image that fails to load shows the image icon,
  and tapping it still opens it in full screen.
- The new messages dot in the channel list no longer stays on while you are in
  the channel until you leave and come back. Sending a message now also marks
  the channel read on the server (before, the server kept the old read mark and
  the dot came back when the app reconnected), and an open channel marked unread
  again by the server's list, or by a read that failed to reach it, is marked
  read again.
