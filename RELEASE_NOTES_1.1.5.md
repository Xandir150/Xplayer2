# XPlayer2 1.1.5

This release is about glasses: more models that the app switches to 3D by itself, and fixes for what 1.1.4 broke on some phones.

> **Updated on 29 December: build 43.** It adds the two points under "New in build 43". The version is still 1.1.5; install it over build 42.

## New in build 43

- **2D→3D is faster on many phones.** It now runs on the graphics chip. Before, on phones without a driver for the neural chip, it ran on the main processor without saying so. On a Galaxy S23 Ultra the depth of one picture now takes about 10 ms instead of about 80.
- **Swapping the eyes has its own window.** The button in the top bar no longer swaps them at once: it shows which picture each eye sees, with a switch. The swap is off again for everyone after the update. If you need it, turn it on once more.

## Glasses

**New in the list**

- **VITURE Beast and Pro 2**
- **XREAL 1 Pro+ and Aura**
- **RayNeo GT Max**, which 1.1.4 took for the GT

**The app now switches these between 2D and 3D by itself**

- **XREAL One, One Pro and 1S**, and the new 1 Pro+ and Aura, over their network link
- **XREAL Air 2 Ultra**: the command went to the wrong place before
- **VITURE One, One Lite, Pro, Luma, Luma Pro and Luma Cyber**, now in the Google Play version too

**All glasses that the app switches**

| Brand | Models |
|---|---|
| XREAL | Air, Air 2, Air 2 Pro, Air 2 Ultra, One, One Pro, 1S, 1 Pro+, Aura |
| VITURE | One, One Lite, Pro, Pro 2, Luma, Luma Pro, Luma Cyber, Beast |
| RayNeo | Air 3s Pro, Air 4 Pro, GT, GT Max |
| Rokid | Air, Max, Max 2, Max Pro |

XREAL xbx a01 / a01+ and VITURE Luma Ultra are recognised, but you switch them with their own button. Other glasses with USB-C video work as a screen.

We own only an XREAL Air 2 Pro. Support for the other new models follows published descriptions of their protocols and has not been tried on the glasses themselves. If yours do not switch, please [open an issue](https://github.com/Xandir150/Xplayer2/issues) with the model of the glasses and of the phone.

## Fixed

- Some glasses could be taken for a screen built into the phone. The film then stayed on the phone, the remote did not open and the phone's screen did not go dark.
- PC Link on the phone's own screen turns with the phone again, also when the glasses mirror it.
- If a phone cannot send the glasses a 3D picture (3840 × 1080), they no longer stay black: the app switches them back to 2D and says why.

## Good to know

- There is one version for GitHub and Google Play now. The VITURE SDK is gone; the app speaks to the glasses itself, and it fits phones with 16 KB memory pages.
- **New: the app sends crash reports and basic statistics to Google Firebase**: the models of the glasses and of the phone, the Android version, the size and name of the connected screen, and problems with showing a picture on the glasses. No film names, links or files, and no advertising ID.
