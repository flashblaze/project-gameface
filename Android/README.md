# Project Gameface Android
Project Gameface for Android introduces a novel way to navigate Android devices by using a virtual cursor.  Through the device's camera, it seamlessly tracks facial expressions and head movements, translating them into intuitive and personalized control. Developers can now build applications where their users can configure their experience by customizing facial expressions, gesture sizes, cursor speed, and more.

We are using the Android accessibility service to create a new cursor and are leveraging MediaPipe’s Face Landmarks Detection API to program the cursor in a way so it moves according to a user’s head movement. 

# Getting Started

## Prerequisites
1. Android Studio
2. Physical Android Device (Need to use camera.)

## Running the project
You can follow the easy steps below to setup a local instance of Project Gameface for Android:
1. Clone the repository to your local machine.
2. Open Android Studio and open the project.
3. Wait for Android Studio sync this project and download any dependencies.
4. Once the project is synced, you can build and run the app.

<img src="assets/main_page.png" width="600">

## Mobile action binding settings

Within the Face Landmarks Detection API, there are 52 face blendshape values which represent the expressiveness of 52 facial gestures such as raising left eyebrow or mouth opening. We use some of these 52 values to effectively map and control a wide range of functions, offering users expanded possibilities for customization and manipulation. We are also leveraging blendshapes coefficients which gives developers an ability to set different thresholds on each specific expression and this helps them customize the experience.



<img src="assets/bind_page.png" width="600">
You can set the following mobile actions and customize a specific facial expression for each action:


- Tap  - Execute a tap where the cursor is (Default: Open mouth)
- Home - Go to home screen of your Android device
- Notification - Open the notification panel of your Android device
- Pause/Unpause cursor - Pause or unpause Gameface virtual cursor movement 
- Reset cursor to center  - Move cursor to screen center (Default: Mouth right)|
- Drag and hold - Set start and end points for dragging (Default: Mouth left)
- All apps - Open all apps page (available in Android version > 12)


# Settings
## Cursor speed settings
<img src="assets/speed_page.png" width="200">


Developers can customize the cursor speed settings for the cursor in each direction and also enable specific advanced settings as shown below:

- Move up   - Cursor speed in the upward direction  
- Move down  - Cursor speed in downward direction    
-  Move left  - Cursor speed in left direction        
-  Move right - Cursor speed in right direction       
-  Smooth pointer  - Adjust the amount of cursor smoothness           
-  Smooth blendshapes  - Reduces the chance of triggering an action by accident but you'll need to hold your face gesture a bit longer.           
-  Hold time(ms)  - Hold action time in milliseconds
 

# Gaze scrolling (added in this fork)
This fork adds two things next to Gameface, both using the same MediaPipe Face Landmarker: a test that measures how well the phone can tell where you are looking, and a service that scrolls the browser from it. Everything runs on the device; camera frames are not stored or sent anywhere.

## Gaze Test
A second launcher icon, **Gaze Test**. It needs only the camera permission.

1. Hold the phone the way you read on it and tap **Start**.
2. Look at each dot until the next one appears. Every few dots it asks you to hold the phone a little differently (tilt it, move it nearer or further, shift it in your hand). It takes about a minute and a half.
3. Read the report. The dots from the first four grips are used to fit your eyes to the screen; the dots in the fifth grip are scored, so the numbers describe positions and a grip the fit has not seen.

The report gives the vertical error in centimetres and how often the estimate landed in the correct third of the screen. Use the label field and the dark-background box to tell runs apart (lighting, glasses, posture).

Each run saves its report and every sample as CSV on the phone. To copy them to a computer:

```
adb pull /sdcard/Android/data/com.google.projectgameface/files/ gaze-runs
```

Every run that could be scored replaces the calibration Gaze Scroll uses.

## Gaze Scroll
An accessibility service with a Quick Settings tile.

### Setup
1. Finish one Gaze Test run.
2. In Settings > Accessibility > Installed apps, turn on **Gaze Scroll**.
3. Add the **Gaze Scroll** tile to Quick Settings.
4. Open a page in Chrome, Brave, Firefox or Samsung Internet and tap the tile.
5. A dot appears over the page with a ring closing in on it. Look at the dot until it goes away, about two seconds. That lines the calibration up with how you are holding the phone now.

### What it does
- **Moving on:** looking at the lower part of the screen (below about 70% of its height) moves the page on, faster the lower you look. Speed builds up gradually, so a glance down barely moves the page.
- **Moving back:** look up and hold for a second and a half. Either look near the top of the screen (above about 30% of its height), or look up from where you were reading into the upper half. The page keeps moving back until you look down past the middle again.
- **Reading around the middle** leaves the page still.
- **Your finger wins:** touching the screen stops it for two seconds.
- **When it runs:** only while the tile is on, one of the browsers above is in front and the screen is on. The camera is closed the rest of the time.
- A thin strip on the right edge shows where it thinks you are looking and the lines where moving on and moving back start.
- **If it starts feeling off** after you change how you hold the phone, switch the tile off and on to get the dot again. Gaze Test is only needed again if that does not help.

The service sends scroll gestures and cannot read what is on screen.

## What has been measured
On one phone (Galaxy S24, Android 17) with one person, in portrait:

- Fitted in one grip and held steadily, in normal and in dim light: 0.4 to 0.55 cm average vertical error, with 92% to 100% of camera frames in the correct third of the screen.
- Fitted in one grip, then scored after a small grip shift: about 1 cm average error. The order of positions is kept, but looks at the bottom of the screen are estimated too high.
- Fitted across four grips and scored in a fifth, with deliberately large changes between them: 1.3 to 1.6 cm depending on how the fit was tuned, with looks at the bottom of the screen read 2 to 3.5 cm too high. Asking for several grips has not made the estimate hold across grips.

## Known limitations
- Where the estimate puts a look depends on how the phone is held. Within one grip it is steady to about half a centimetre; a different grip shifts and squeezes it by a centimetre or more, and a fit from one session does not carry over to another. Gaze Scroll's lines were tuned by feel against this, so after a big change of posture run Gaze Test again.
- It only notices your finger while its own drag is in progress. If you start scrolling by hand while it is idle and your gaze then triggers it, its gesture cancels yours.
- Moving back is done in short drags to stay clear of the browser's pull-to-refresh. That has not been tried at the very top of a page.
- Portrait only.
- Android 17's Advanced Protection mode blocks accessibility services like this one.
- The package name and app icon are still Gameface's.

## Building this fork
```
cd Android
./gradlew installDebug
```

`./gradlew testDebugUnitTest` does not compile at the moment because of a test inherited from upstream (`GestureSizeActivityTest`). The tests for the code added here are `GazeFeaturesTest`, `GazeSessionTest`, `RidgeRegressionTest`, `ScrollControllerTest` and `ScrollFingerTest`.

