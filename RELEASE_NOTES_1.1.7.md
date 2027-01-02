# XPlayer2 1.1.7

Everything since 1.1.5.

## Highlights

- **Your media server.** Jellyfin, Emby and Plex: find the server, sign in and watch.
- **More links and places.** Shared links of Dropbox, pCloud, Nextcloud and PeerTube play in the app, and FTP folders work like network drives.
- **Next and previous video**, and subtitle files next to a film.
- **2D→3D uses the graphics chip on more phones.**

## Media servers

- The Network tab shows a Jellyfin, Emby or Plex server that it finds at home. You can also type its address.
- Your library in the app: what you are watching, what is next, posters, seasons and episodes, and a filter for the open list.
- A film goes on where you stopped it, and the server is told where that is.
- The sign-in is kept on the phone, encrypted and left out of backups. Signing out of Jellyfin or Emby also ends the session on the server, if the server can be reached.
- We have tried it with a real Emby server. A sign-in to Plex with a real account has not been tried yet: if something does not work, please [open an issue](https://github.com/Xandir150/Xplayer2/issues).

## Links and folders

- A link to a film shared in **Dropbox, pCloud, Nextcloud or ownCloud**, and a link to a **PeerTube** video: paste it on the Network tab or share it to XPlayer2. Links to folders are not supported.
- **FTP**: add an `ftp://` folder or paste a link, then browse and play it.

## Watching

- **Next and previous video** in a network drive, FTP, DLNA, media server, cloud or VK list: in the player, on the phone remote, in the notification and with the media keys. The next part of a series starts by itself.
- **Subtitle files** next to a film on a network drive, an FTP server or a media server are shown with it, and you can open a subtitle file by hand. SMI (SAMI) files work, and old files in other encodings are read correctly.
- A paused film is clean: the controls leave after a few seconds and come back at a touch.
- **XREAL Air glasses:** the film pauses when you take the glasses off and goes on when you put them back on. If they are off for more than 5 minutes, the film stays paused. Tried on Air 2 Pro only. It does not work with XREAL One glasses or on XREAL Beam.

## 2D→3D

- Phones whose graphics chip the library did not know, many new ones among them, now try the graphics chip before the main processor.
- Closing or updating the app while 2D→3D starts no longer counts against the graphics chip. If 1.1.5 had turned the graphics chip off on your phone, 1.1.7 tries it once more.
- After a seek, the depth of the old place is no longer used for the new one. 3D returns a moment later.
- When 2D→3D cannot start, the phone and the glasses say so.
- The model downloads more reliably on a new installation.

## Fixed

- A link to an RTSP or Smooth Streaming video no longer crashes the app. It says that the format is not played.
- A crash after a quick tap in the history.
- Posters are no longer lost when you open another film while the app looks for them.
- PC Link: touch and mouse input is more dependable while a connection starts and ends.

## Good to know

- Android 10 and 11: a browser no longer offers XPlayer2 for a video link that comes without a file type. Share the link to the app instead.
- The app now sends anonymous usage events to Google Firebase: the kind of source of a film (never its name or address), video size and codec, whether 2D→3D started, and failures. The full list is at [xplayer2.app/privacy](https://xplayer2.app/privacy#data).
