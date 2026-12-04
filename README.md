# Project Gameface
Project Gameface helps gamers control their mouse cursor using their head movement and facial gestures.

# About this fork
This fork adds an experiment on Android that is separate from the Gameface cursor: **scrolling the browser by where you look**. Gameface itself is unchanged.

- **Gaze Test** measures how well the front camera can tell where on the screen you are looking, and produces a calibration.
- **Gaze Scroll** uses that calibration to scroll the page as you read: looking low on the screen moves the page on, looking at the top moves it back. It is switched on and off from a Quick Settings tile.

It is an early prototype, tried on one phone by one person. Setup, behaviour and limitations are in the [Android README](/Android/README.md#gaze-scrolling-added-in-this-fork).


Project Gameface available in two platforms:
- [Windows](/Windows/)
- [Android](/Android/)


# Model used
MediaPipe Face Landmark Detection API [Task Guide](https://developers.google.com/mediapipe/solutions/vision/face_landmarker)  
[MediaPipe BlazeFace Model Card](https://storage.googleapis.com/mediapipe-assets/MediaPipe%20BlazeFace%20Model%20Card%20(Short%20Range).pdf)  
[MediaPipe FaceMesh Model Card](https://storage.googleapis.com/mediapipe-assets/Model%20Card%20MediaPipe%20Face%20Mesh%20V2.pdf)  
[Mediapipe Blendshape V2 Model Card](https://storage.googleapis.com/mediapipe-assets/Model%20Card%20Blendshape%20V2.pdf)  


# Application
- Control mouse cursor in games.
- Intended users are people who choose to use face-control and head movement for gaming purposes.

# Out-of-Scope Applications
* This project is not intended for human life-critical decisions 
* Predicted face landmarks do not provide facial recognition or identification and do not store any unique face representation.


