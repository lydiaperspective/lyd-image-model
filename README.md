# LYD Image Model

An Android app for making real-scale 2D outlines from photos. Kotlin, Jetpack Compose, native Android image processing, optional on-device ML Kit segmentation. No account or cloud processing required.

## Single photo

1. Put the object on a matte white surface. Put an accurate ruler beside it, in the same plane as the surface being measured. Use a flat rectangular reference (measured piece of paper or ruler) if you plan to correct perspective.
2. Take or import a photo. On Pixel 10 choose the rear 1× camera, avoid portrait blur, ultrawide or digital zoom, and keep the object and reference fully visible. The camera app provides its normal image processing; this app receives the full-size photo, decodes orientation metadata, and limits the working image to 2,400 pixels on the longest edge to bound memory usage.
3. Inspect straight ruler edges using the grid. If needed, adjust the residual radial distortion coefficient and apply it. Zero leaves the captured image unchanged.
4. Correct perspective by tapping the four corners of a measured rectangle in clockwise order (top-left, top-right, bottom-right, bottom-left), and entering the actual width and height in mm. The entire photo is projected onto that plane. Skip if the picture is already directly overhead.
5. Use the rectangle scale, or tap two widely separated ruler marks and type their actual separation in mm/cm/in. Pinch to zoom and drag handles. Adjust the scale by ±10% if a reference dimension needs tuning.
6. Trace the outline. **White** selects the connected foreground component you tap, excluding other separate objects such as a ruler. **AI mask** uses optional Google ML Kit subject segmentation and a confidence slider; the ML model is downloaded through Google Play services when first used (an internet connection may be needed). Hardware acceleration is implementation/device dependent; there is no guaranteed NPU execution. **Manual** lets you tap and drag a polygon, useful when the object has little contrast. White and AI modes preserve visible interior rings (holes); manual mode creates a single ring.
7. Check the scale and shape, then export an SVG (millimetre viewport and actual dimensions) or DXF (closed polylines with millimetre units). SVG is useful in Inkscape and FreeCAD; DXF is suitable for many sketch/CAD workflows. Verify import size before fabrication.

## Guided multi-photo scan

Choose **Multi-photo** for planar multi-view reconstruction. Keep the object and a measured rectangular reference fixed in place together. Photograph from overhead and then from two slightly different camera positions. For each frame, mark the same four *physical* reference corners, correct lens/perspective, confirm the shared reference scale and trace the object. Accept each view. From three accepted views, the app aligns all loops in a common millimetre coordinate system (reference corner as the origin) and takes a strict majority of rasterized foreground masks. It shows each source outline and the combined outline, an all-view intersection/union agreement score and sampling grid size. Add up to nine views or remove a bad final view.

This is calibrated **planar** photogrammetry, not structure-from-motion, depth estimation or a 3D scanner. Shadows, occlusion, or a tall object can produce different silhouettes. The reference and the contour measured must be coplanar. A ruler line alone calibrates size but cannot resolve projective distortion; a wide, accurately measured rectangle is much more reliable than a narrow ruler for perspective. An AI mask is not a metrology system. The agreement metric is a consistency check, not a precision guarantee. Cross-check a real dimension before cutting or 3D printing. Models remain in the current editing session until exported.

## Build

Install Android SDK 35, JDK 17 and Gradle 8.9, then run:

```sh
gradle :app:testDebugUnitTest :app:assembleDebug
```

The GitHub Actions workflow runs the unit tests, builds a debug APK, and uploads it under **lyd-image-model-debug**. Download the artifact from the Actions run and extract the APK. Debug signing is for testing; a stable release signing key is needed for update-compatible releases.

Minimum Android 9 (API 28). On-device images are handled using a temporary, private capture file and the system image picker; exported files are written to the location you choose.
