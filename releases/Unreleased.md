## Changes

- The app now looks for a new version whenever you open it or come back to it,
  at most once an hour. Before, coming back from the background asked at most
  once a day.

- While **Salvar** or **Compartilhar** in the viewer downloads a file, the
  button turns into a ring that fills up and the top bar shows how much has
  arrived, such as "12,3 MB de 33,1 MB".

- In a conversation, **Baixar** on a file or audio and **Baixar vídeo** or
  **Compartilhar vídeo** in the message menu show a floating popup with the
  file name, a bar of how much has arrived and a **Cancelar** button.

## Fixes

- Saving a large file with **Baixar** or **Salvar** could fail for lack of
  memory, because the whole file was read before being written. It now goes
  straight to Downloads as it arrives, and a cancelled or failed download
  leaves nothing there.

- Opening a video full screen and closing it again no longer downloads it again
  from the start: full screen takes over the card's player, with what it had
  already downloaded, and closing it gives the video back to the card at the
  same point, playing or paused (with a play button) as it was.

- Profile pictures no longer go blank after the app was closed or in the
  background. The app no longer asks the server again for every picture when it
  comes back: a change made while it was connected shows at once, and one made
  while it was away shows when the picture appears and its last check is an
  hour old, so each picture is asked for at most once an hour (someone with no
  picture included). Opening someone's profile also checks their picture, even
  within the hour. A picture on screen stays until the new one arrives, and
  stays if that fails.

- Tapping the message field while a conversation was still sliding in could
  stop the slide halfway and leave a strip of the channel list on the left of
  the chat. A tap no longer stops the slide, and a panel left between open and
  closed finishes on its own.
