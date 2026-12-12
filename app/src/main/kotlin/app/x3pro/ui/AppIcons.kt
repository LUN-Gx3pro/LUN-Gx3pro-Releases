package app.x3pro.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * The handful of icons the app UI needs, as inline vectors, so we don't pull
 * in androidx.compose.material:material-icons-extended (tens of MB of vectors)
 * for a few glyphs. Path data is the standard Material 24dp set.
 */
private fun materialIcon(name: String, pathData: String, autoMirror: Boolean = false): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = autoMirror).apply {
        addPath(PathParser().parsePathString(pathData).toNodes(), fill = SolidColor(Color.White))
    }.build()

val IconWifi: ImageVector = materialIcon(
    "Wifi",
    "M1,9l2,2c4.97,-4.97 13.03,-4.97 18,0l2,-2C16.93,2.93 7.08,2.93 1,9z" +
        "m8,8l3,3 3,-3c-1.65,-1.66 -4.34,-1.66 -6,0z" +
        "m-4,-4l2,2c2.76,-2.76 7.24,-2.76 10,0l2,-2C15.14,9.14 8.87,9.14 5,13z",
)

val IconCar: ImageVector = materialIcon(
    "DirectionsCar",
    "M18.92,6.01C18.72,5.42 18.16,5 17.5,5h-11c-0.66,0 -1.21,0.42 -1.42,1.01L3,12v8c0,0.55 0.45,1 1,1" +
        "h1c0.55,0 1,-0.45 1,-1v-1h12v1c0,0.55 0.45,1 1,1h1c0.55,0 1,-0.45 1,-1v-8l-2.08,-5.99z" +
        "M6.5,16C5.67,16 5,15.33 5,14.5S5.67,13 6.5,13 8,13.67 8,14.5 7.33,16 6.5,16z" +
        "M17.5,16c-0.83,0 -1.5,-0.67 -1.5,-1.5S16.67,13 17.5,13s1.5,0.67 1.5,1.5 -0.67,1.5 -1.5,1.5z" +
        "M5,11l1.5,-4.5h11L19,11H5z",
)

val IconCast: ImageVector = materialIcon(
    "Cast",
    "M21,3L3,3c-1.1,0 -2,0.9 -2,2v3h2L3,5h18v14h-7v2h7c1.1,0 2,-0.9 2,-2L23,5c0,-1.1 -0.9,-2 -2,-2z" +
        "M1,18v3h3c0,-1.66 -1.34,-3 -3,-3z" +
        "M1,14v2c2.76,0 5,2.24 5,5h2c0,-3.87 -3.13,-7 -7,-7z" +
        "M1,10v2c4.97,0 9,4.03 9,9h2c0,-6.08 -4.93,-11 -11,-11z",
)

val IconChecklist: ImageVector = materialIcon(
    "Checklist",
    "M22,7h-9v2h9L22,7zm0,8h-9v2h9v-2zM5.54,11L2,7.46l1.41,-1.41 2.12,2.12 4.24,-4.24 1.41,1.41L5.54,11z" +
        "M5.54,19L2,15.46l1.41,-1.41 2.12,2.12 4.24,-4.24 1.41,1.41L5.54,19z",
)

val IconDiagnostics: ImageVector = materialIcon(
    "Diagnostics",
    "M19,3H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2z" +
        "m0,16H5V5h14v14zM7,10h2v7H7v-7zm4,-3h2v10h-2V7zm4,6h2v4h-2v-4z",
)

val IconUpdate: ImageVector = materialIcon(
    "Update",
    "M21,10.12h-6.78l2.74,-2.82c-2.73,-2.7 -7.15,-2.8 -9.88,-0.1 -2.73,2.71 -2.73,7.08 0,9.79" +
        "s7.15,2.71 9.88,0c1.36,-1.35 2.04,-2.92 2.04,-4.9h2c0,1.98 -0.88,4.55 -2.64,6.29" +
        "-3.51,3.48 -9.21,3.48 -12.72,0 -3.5,-3.47 -3.53,-9.11 -0.02,-12.58s9.14,-3.47 12.65,0L21,3v7.12z" +
        "M12.5,8v4.25l3.5,2.08 -0.72,1.21L11,13V8h1.5z",
)

val IconSettings: ImageVector = materialIcon(
    "Settings",
    "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58" +
        "c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96" +
        "c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84" +
        "c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33" +
        "c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58" +
        "C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61" +
        "l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54" +
        "c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94" +
        "l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94z" +
        "M12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6 3.6,1.62 3.6,3.6 -1.62,3.6 -3.6,3.6z",
)

val IconCheckCircle: ImageVector = materialIcon(
    "CheckCircle",
    "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2z" +
        "m-2,15l-5,-5 1.41,-1.41L10,14.17l7.59,-7.59L19,8l-9,9z",
)

val IconError: ImageVector = materialIcon(
    "Error",
    "M12,2C6.47,2 2,6.47 2,12s4.47,10 10,10 10,-4.47 10,-10S17.53,2 12,2z" +
        "m1,15h-2v-2h2v2zm0,-4h-2V7h2v6z",
)

val IconPowerOff: ImageVector = materialIcon(
    "PowerOff",
    "M13,3h-2v10h2V3z" +
        "M17.83,5.17l-1.42,1.42C17.99,7.86 19,9.81 19,12c0,3.87 -3.13,7 -7,7s-7,-3.13 -7,-7" +
        "c0,-2.19 1.01,-4.14 2.58,-5.42L6.17,5.17C4.23,6.82 3,9.26 3,12c0,4.97 4.03,9 9,9s9,-4.03 9,-9" +
        "c0,-2.74 -1.23,-5.18 -3.17,-6.83z",
)

val IconArrowRight: ImageVector = materialIcon(
    "ChevronRight",
    "M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z",
    autoMirror = true,
)

val IconArrowBack: ImageVector = materialIcon(
    "ArrowBack",
    "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z",
    autoMirror = true,
)

val IconBt: ImageVector = materialIcon(
    "Bluetooth",
    "M17.71,7.71L12,2h-1v7.59L6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 11,14.41V22h1l5.71,-5.71 -4.3,-4.29 4.3,-4.29zM13,5.83l1.88,1.88L13,9.59V5.83zm1.88,10.46L13,18.17v-3.76l1.88,1.88z",
)

val IconGps: ImageVector = materialIcon(
    "LocationOn",
    "M12,2C8.13,2 5,5.13 5,9c0,5.25 7,13 7,13s7,-7.75 7,-13c0,-3.87 -3.13,-7 -7,-7zm0,9.5c-1.38,0 -2.5,-1.12 -2.5,-2.5s1.12,-2.5 2.5,-2.5 2.5,1.12 2.5,2.5 -1.12,2.5 -2.5,2.5z",
)
