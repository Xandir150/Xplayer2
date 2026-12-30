Lazy 3D depth model
====================

The "Lazy 3D" toggle synthesises stereo depth on top of any 2D source by running a
monocular-depth network per frame. The model is NOT bundled in the APK and is not part
of the source code: we train, update and publish it separately.

The license of this repository does not cover the model, and you must not use it
outside XPlayer2 without our permission.

Download and update
-------------------
The app downloads the model in the background after it starts, on an unmetered network,
or on first use (on a metered network only after you agree). After a start it also
compares the cached copy with the published one and replaces it when they differ. The
comparison uses the SHA-256 that GitHub states for the release file, so publishing a
model needs no app release. The hash only shows that another file is there. The app does
not refuse a model because of it: a file other than the announced one is used, and asked
for again a day later. When that hash cannot be read, only the size is compared. The
old copy stays until the new one is complete and loads. "Loads" is a check on the CPU
of the file type and of the input and output below. It does not test the GPU.

The address is in DepthModelManager (release tag `models-v1`). The file name is a fixed
slot and says nothing about the model in it.

Publishing a model
------------------
Test the file on phones first, on the GPU and the CPU. Then replace the file of the same
name in the release. To undo, publish the previous file again.
Released apps up to 1.1.4b1 compare only the size and do not check that a model loads.
Give each new model a size that no earlier published model had.
GitHub removes the old file before it accepts the new one. A first download in that
gap fails and can be repeated.

Input and output
----------------
  input  : float32 [1,256,256,3] RGB, ImageNet-normalised
  output : float32 [1,256,256,1] inverse depth (higher = nearer)
A model with another contract needs an app change (DepthEstimator).

Manual / offline install
------------------------
Drop a `.tflite` file named as `DepthModel.filename` into this `assets/` folder and
rebuild. The bundled copy takes priority over the download and is never updated.

Credits
-------
View-synthesis math (depth -> per-eye disparity, edge dilation) is adapted from the ideas
in nagadomi/nunif (iw3): https://github.com/nagadomi/nunif . Algorithm only.
