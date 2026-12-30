# XPlayer2: next release

## New look

- A dark cinema look with a lavender accent. The film you stopped at comes first, on a phone as
  a large card.
- Films in the history have a picture: the poster from the source or, after some minutes of
  watching, a frame of the film.
  The same picture stands behind the touchpad of the remote. Pictures stay on the phone and go when the film is
  removed from the history.
- On a TV box the remote starts at the last film, and the selected tab or button has a clear frame.
  So do the player's buttons, the rows of a list and the buttons of a question. One press on the
  seek bar moves 10 seconds, not a twentieth of the film. In a network folder the remote starts at
  the first film, and going back returns to the folder you left.
- Deleting works the same everywhere: films, network sources and computers go with a swipe or a long
  press, and "Undo" brings them back, with the picture, the place in the film or the saved
  password. Sources and computers also have a delete button. All of it works with a TV remote.

## 3D

- The glasses switch between 2D and 3D by themselves when a film needs it, at the highest refresh
  rate they have. The remote has the same list of modes as the main screen.
- 3D films without a tag in the name are recognised from the picture.
- 2D→3D has a new depth control on the remote (100 to 250%), asked for in issue 13.
- A 3D film on glasses in 2D shows both pictures side by side, so you see that the glasses have to be
  switched to 3D.
- On the phone held upright, a 3D film is shown as one normal picture.
- A new 2D→3D model now arrives by itself, without an app update.
- 2D→3D is steadier: the depth no longer flickers with the grain of a film, and black bars no longer
  take a part of the depth.

## Screen that stays in place (3DoF)

- The screen no longer drifts away.
- Turned on for the first time, it follows you and is curved. Your own choice is kept.

## Menu in the glasses
- Much larger text, readable at a glance.
- Always shows how to use it: nod to scroll, turn the head to change the tab, lean to the right shoulder and hold to start, to the left to go back. The row fills up while you hold, so a jerk of the head starts nothing, and the hint of a gesture lights up when it is understood.
- It is there only while the glasses really send head readings. Otherwise the glasses say to choose a film on the phone.

## Glasses as the only screen (XREAL Beam, TV boxes)

- In 3D the film menus and short messages are shown to both eyes, in the same place.
- "Auto" picture format keeps the shape of the film; it no longer stretches it over the screen.
- 3D with square or upright pictures is no longer shown twice too wide, and the "Shift" switch no
  longer squeezes over-under films.
- On XREAL Beam the app is now driven by its buttons, with a clear frame around the choice, and 3D
  films run more evenly.
- After a list closes, the focus is back on the button that opened it. The "More" panel has a
  button for the 2D→3D depth.
- Text in 3D forms can be typed with a remote: press OK on a field.
- On XREAL Beam and boxes like it a link, a network folder or a computer's address can be typed
  with the buttons: the app shows its own keyboard there.
- PC Link: in 3D the computer's name, the sound button and the figures are shown to both eyes, and
  the remote reaches them: an arrow or OK shows where you are.
- PC Link: the picture no longer stays black on XREAL Beam and other devices whose video decoder
  has no low-latency mode.

## Remote

- Screen lock and aspect ratio share one row.
- In a sheet, picking a 3D format no longer moves the buttons under your finger.

## Films and links

- The list of sound tracks shows the language, the name and the format, such as Dolby Digital 5.1,
  and no bit rate.
- The sound menu has no "Spatial audio" item any more. Where the phone has spatial sound on for
  the headphones, 5.1 and 7.1 films go through it, as loud as before. Otherwise the app mixes them
  to stereo itself.
- Quiet films play as loud as the others. The app measures the sound and raises it by up to 15 dB,
  without distorting loud scenes. Loud films stay as they are.
- 5.1 and 7.1 films: the sound menu has a "Subwoofer" switch that adds the subwoofer channel to the
  stereo sound. It is off at first and is remembered.
- HDR films have their real colours in the glasses, in 2D→3D and on the picture in the history. They
  were grey and washed out.
- A film that runs on a television or a monitor moves to the glasses when you plug them in.
- When a DLNA server gives its films new addresses, a film keeps its place, its tracks and its
  picture, and no other film gets them.
- A film stops when you take the glasses off, unplug them or go back to the library, and goes on
  from the same place later.
- A partly downloaded mkv plays up to where it ends, and says so there.
- Links to video files and playlists by their extension open in the app.
- A link to a film shared in Dropbox, pCloud, Nextcloud or ownCloud, and a link to a PeerTube
  video, play in the app: paste it on the Network tab or share it to XPlayer2.
- The same link can be opened again after the film was closed.
- Back from a film opened in a VK, Yandex Disk or Mail list returns to that list.
- Films run more evenly in the glasses: each frame is shown at its own moment.
- A film from the network (media server, network drive, link, VK, YouTube and so on) is held up
  to a minute ahead, so a short pause of the network does not stop it. A film from your home network that did stop gathers
  10 seconds before it goes on.
- Streams with several qualities (YouTube, VK, OK, Yandex Disk, HLS and DASH links) start at once
  in a smaller picture and get sharper in a few seconds, as fast as your link allows. In VK, OK and
  Yandex Disk this is the new "Auto" quality: the fixed ones are still in the list, and the player
  goes to them by itself if Auto does not play.
- The picture follows the screen: with 1080p glasses or on a phone a flat film is loaded at about
  1080p, on a 4K television at 4K. A 3D film with both pictures in one frame still takes 4K. A
  quality picked by hand is played as picked.
- YouTube videos longer than about 18 minutes follow the link too.
- A paused film is clean: the controls leave after a few seconds and come back at a touch.
- Next and previous video: in a network drive, FTP, DLNA, cloud or VK list, with the buttons of
  the player and of the phone remote and with the media keys. The next part of a series starts by
  itself.
- Subtitle files that lie by a film on a network drive or an FTP server are shown with it, and a
  subtitle file can be opened by hand. SMI (SAMI) files work, and old files in other encodings are
  read correctly.
- 4K films from OK open in 4K again: the player took the 1440p file and called it 2160p.

## Network

- FTP: add an `ftp://` folder or paste a link, and browse and play it like a network drive.
- Away from home, or with the server switched off, a film from the history says within seconds that
  the server is not available. Its place, tracks and picture stay for the next time.
- Old network drives are found again. Logins for network sources are saved.
- The PC desktop is shown at its true size, so small text is sharper.
- A link to a page without a video, and a shared text without a link, now say so.
- The Network tab says when it is still searching, when it found nothing, and when Android does not let it use the local network.
- The VK, Yandex Disk and Mail.ru lists say when they could not be loaded and have a Retry button.
- A PC desktop without 3D is shown whole to each eye in glasses that stand in 3D.
- The extra screen of PC Link gets the size of the picture your glasses show to one eye, so nothing is
  stretched. It needs the new version of the server on the PC.
- When the connection to the PC is lost, the glasses say so and not only the phone.
- PC Link is encrypted. Update the server on the PC as well.
- PC Link sound no longer breaks up when the PC's Wi-Fi keeps pausing for a moment.
- PC Link passes the game controllers of the phone on to games on the PC, with rumble, the light, the
  touchpad, motion and the battery of a PlayStation controller. Hold Options for a second and the
  controller is the mouse of the PC. It needs the new version of the server on the PC.
