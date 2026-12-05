package com.dji.sdk.sample.takpilot2

import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.dji.sdk.sample.R
import com.taklite.util.AppLog

/**
 * Pilot field guide: what each control does, in tabs the pilot opens with one touch.
 *
 * **Audience is the pilot, not a developer.** No class names, no file paths, no SDK talk. A
 * limit that changes a flight decision IS stated plainly.
 *
 * ## The tabs
 *
 * The guide has the same left rail as Pre-Flight Setup. [GuideTab] holds the tabs in rail
 * order, and the SETUP tabs carry the
 * names and the order of the Pre-Flight rail ([FieldGuideTabsTest] holds that). [buildTab] maps
 * each tab to its `tab…` function. `tools/generate_field_guide_md.py` reads [buildTab] to print
 * the handout, so a tab function that is not in [buildTab] is in neither.
 *
 * A topic is: a short Title Case heading (the screen label where there is one), one line that
 * says what it is, then numbered [steps] if there is an action. **One path for each action.**
 * A fact that is true on one tab only is written on that tab only; the Troubleshooting tab
 * repeats facts on purpose and adds none of its own.
 *
 * ## The wording rules
 *
 * **Every pilot-facing string is ASD-STE100 Simplified Technical English, at about 80 %.**
 *  - **One word, one meaning.** A short screen press is "touch", a long one "touch and hold".
 *    A controller button is "press". The airframe is the "aircraft". A marker is a "marker".
 *  - **Approved words**: "make sure" not ensure, "about" not approximately, "let" not allow.
 *  - **Active voice, simple tenses, no -ing forms.** "The app sends the marker", not "the
 *    marker is sent" and not "sending the marker". A noun that is a name stays ("recording").
 *  - **Length**: 20 words at most for an instruction, 25 for a description. Six sentences at
 *    most in a paragraph.
 *  - **Conditions come first**: "If the signal is weak, select Low".
 *  - **A warning opens with the command**, then gives the reason.
 *  - **No idiom, metaphor or humour.** US spelling, as on the screens.
 *  - **On-screen labels are quoted exactly**, also when they are not STE ("Enroll & Connect").
 *  - **Capitals only where the screen has capitals** (LIVE, REC, DIFFERENT). A sentence in
 *    capitals is not a warning; on a page with 25 of them none stands out.
 *
 * ## Boxes
 *
 * A `warn`, a `note` and each string in an entry's `caveats` render as a box. Keep them few:
 * a box that is used on every card has stopped being a box.
 *
 * **Facts that must not be trimmed**, because each one changes what a
 * pilot does: the battery-refusal text, the crosshair angle and error table, the marker refusal
 * conditions, what a marker Delete does NOT do, the certificate rule on channels, the FAA "not
 * an approval" text, the obstacle "no mark is not clear" text, and the light that stops the
 * obstacle sensors.
 *
 * ## Aircraft names
 *
 * The text names an aircraft SERIES ("Matrice 4 series", "M30 series") only where the two
 * differ: the zoom, the dials, R3, the battery gauges and the IR button. Those lines show for
 * every pilot, whatever is connected, because a pilot reads the guide before the aircraft is
 * on. Everything else is written once and names no airframe. Do not write "phone": this build
 * runs on a smart controller.
 *
 * ⚠ DO NOT WRITE THAT THE REST IS "THE SAME ON EACH AIRCRAFT". `M30Profile` lists what nobody
 * has checked on an M30 (the light, the speaker, the Lights button, the thermal colors, the
 * tilt speed, the obstacle settings). The Start tab and the Accessory Panel topic say so;
 * remove an item there when it has been tested on the aircraft.
 *
 * ## Buttons and dials of the controller
 *
 * WHICH button or dial does a thing is written in the Controller tab ONLY (the one place a
 * hardware mapping is written down). Another tab names the function
 * and says "See the Controller tab".
 *
 * ## The icon examples are live views, not pictures
 *
 * Each one is the real toolbar widget ([BatteryGaugeView], [SignalBarsView], [LiveToggleView],
 * [RecordToggleView], the TAK badge) driven into the state the text describes. A screenshot
 * goes stale when an icon changes; these cannot.
 *
 * ## The mode gates
 *
 * The guide must not describe a control that the application mode removes, so the Elevated
 * parts are inside `if (AppMode.…Allowed(…))`. ⚠ THE PRINTED HANDOUT CANNOT SEE THESE GATES: the
 * generator ignores control flow and prints every call. That is why each gated part OPENS with
 * "Elevated mode only." in its own text. Never put a mode-dependent `if … else` INSIDE one
 * call: the generator joins every literal in an argument and prints both halves.
 *
 * `TAKPilot2GoFlightActivity.onKeyDown` is the ground truth for the Controller tab.
 */
/*
 * SIZES SCALED TO THIS PANEL: title 18, tab heading 15, topic and entry
 * titles 12, body 12, entry bodies and tables 11, captions 11. The handout carries no sizes.
 */
class FieldGuideActivity : AppCompatActivity() {

    private lateinit var content: LinearLayout
    private val railItems = mutableListOf<TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_field_guide)
        AppLog.v(TAG, "field guide opened")
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_menu)
        }
        content = findViewById(R.id.fieldGuideContent)
        buildRail()

        // A deep link names an entry, and ANCHOR_TABS says which tab holds it. The extra is
        // used one time: after it, the tab in the intent is the pilot's own choice.
        val anchor = intent.getStringExtra(EXTRA_SCROLL_TO)
        intent.removeExtra(EXTRA_SCROLL_TO)
        showTab(anchor?.let { ANCHOR_TABS[it] }?.ordinal ?: intent.getIntExtra(EXTRA_TAB, 0))
        scrollToAnchor(anchor)
    }

    // ---------------------------------------------------------------- the rail

    /** One rail item for each [GuideTab], and a small heading where a group starts. */
    private fun buildRail() {
        val rail = findViewById<LinearLayout>(R.id.fieldGuideRail)
        var group: String? = null
        for (tab in GuideTab.values()) {
            if (tab.group != null && tab.group != group) {
                rail.addView(TextView(this).apply {
                    text = tab.group
                    setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_text_muted))
                    textSize = 11f
                    letterSpacing = 0.08f
                    setPadding(dp(14), dp(12), dp(8), dp(2))
                })
            }
            group = tab.group
            // The Pre-Flight rail's own style, so the two rails have one definition.
            val item = TextView(this, null, 0, R.style.pfRailItem).apply {
                text = tab.label
                setOnClickListener {
                    AppLog.v(TAG, "tap: guide tab ${tab.ordinal}")
                    showTab(tab.ordinal)
                }
            }
            railItems += item
            rail.addView(item, LinearLayout.LayoutParams(MATCH, WRAP))
        }
    }

    /**
     * Shows one tab and marks its rail item, as the Pre-Flight rail does. An index out of
     * range shows the first tab. The index stays in the intent, as in Pre-Flight, so a
     * rebuilt screen opens on the same tab.
     */
    private fun showTab(requested: Int) {
        val tabs = GuideTab.values()
        val index = if (requested in tabs.indices) requested else 0
        intent.putExtra(EXTRA_TAB, index)
        for ((i, item) in railItems.withIndex()) item.markRailItem(i == index)
        // The rail is longer than the panel is high. A tab that a deep link or a rebuilt
        // screen opens can be below its edge, so the rail moves to show the marked item.
        // Posted: at the first call the rail has no layout yet.
        railItems[index].let { item ->
            item.post {
                item.requestRectangleOnScreen(
                    android.graphics.Rect(0, 0, item.width, item.height), true)
            }
        }
        content.removeAllViews()
        // The Start tab opens with the guide's title; every other tab with its own name.
        if (tabs[index] != GuideTab.START) section(tabs[index].label)
        buildTab(tabs[index])
        spacer(24)
        findViewById<android.widget.ScrollView>(R.id.fieldGuideScroll).scrollTo(0, 0)
    }

    /**
     * ⚠ THE HANDOUT IS PRINTED FROM THIS FUNCTION. The generator reads the branches in this
     * order and prints the function each one names. Keep one call in each branch.
     */
    private fun buildTab(tab: GuideTab) = when (tab) {
        GuideTab.START -> tabStart()
        GuideTab.AIRCRAFT -> tabAircraft()
        GuideTab.MEMORY_CARD -> tabMemoryCard()
        GuideTab.CALIBRATION -> tabCalibration()
        GuideTab.TAK -> tabTak()
        GuideTab.VIDEO -> tabVideo()
        GuideTab.MAP_DATA -> tabMapData()
        GuideTab.AIRDATA -> tabAirData()
        GuideTab.SPEAKER -> tabSpeaker()
        GuideTab.APPLICATION_MODE -> tabApplicationMode()
        GuideTab.FLIGHT_SCREEN -> tabFlightScreen()
        GuideTab.ACTION_BUTTONS -> tabActionButtons()
        GuideTab.MARKERS -> tabMarkers()
        GuideTab.CONTROLLER -> tabController()
        GuideTab.WARNINGS -> tabWarnings()
        GuideTab.TROUBLESHOOTING -> tabTroubleshooting()
        GuideTab.FLIGHT_RECORDS -> tabFlightRecords()
    }

    private fun modePrefs(): android.content.SharedPreferences =
        getSharedPreferences(com.dji.sdk.sample.tak.TakConnectActivity.PREFS, MODE_PRIVATE)

    // ---------------------------------------------------------------- Start

    private fun tabStart() {
        title("TAKPilot2 Field Guide")
        lede("Touch a name at the left to open that part of the guide. Read the guide before " +
            "you fly.")

        sub("What the App Does")
        body("TAKPilot2 flies your DJI aircraft and puts it on the TAK map of your team.")
        bullet("Your team sees the position, heading and altitude of the aircraft, and the " +
            "point on the ground where the camera looks.")
        bullet("You put markers on what you see. Your team gets them in a few seconds.")
        bullet("The app can send live video to a server of your team.")
        note("Do the firmware updates and the aircraft registration in the DJI app first. " +
            "Not here. You can do the calibrations here: Pre-Flight Setup > Calibration.")
        body("A red TAK icon means that your team cannot see the aircraft or your markers. " +
            "The aircraft still flies correctly.")

        sub("Home")
        table(
            "Button | Function",
            "ENTER FLIGHT | Opens the flight screen.",
            "Pre-Flight Setup | The settings. Do them on the ground.",
            "Field Guide | This guide.",
            "Data Sync | The data feeds of the TAK server.",
            "Debug Log | The log for a fault report. Also the system resources switch " +
                "and the SRT video latency.",
            "STOP / QUIT | Stops the app.",
        )
        body("The ENTER FLIGHT card shows what the app reads now. It shows the permissions, " +
            "the network, the TAK connection, the video server and the settings that are in " +
            "the aircraft. Read the card before each flight. A dash means that the app did not " +
            "read that value.")
        body("Two lines in a box at the bottom of the card show the airspace. The first line " +
            "has one form: the class of the airspace, then SEG when the aircraft is in a " +
            "segment, then the height. Example: Class D - SEG - 200 ft AGL. The height is " +
            "the FAA grid value at the position of the aircraft: red to 50 ft, orange to " +
            "150 ft, yellow to 250 ft, green above that. Where the FAA grid has no value, " +
            "the height is 400 ft, and the line is green in Class G. In Class B, C, D or a " +
            "Class E surface area with no grid value the line is red and shows No Grid: you " +
            "must have an authorization there. MAX ALT and RTH are the altitude limits in " +
            "the aircraft: green when the limit is not above the FAA grid value or in " +
            "Class G, red when it is above. A dash shows a limit that the aircraft did not " +
            "report yet. The border of the box has the color of the first line.")
        body("GEO UNLOCK shows if a DJI unlock certificate is on in the aircraft.")

        sub("Controls by Aircraft")
        table(
            "Item | Matrice 4 series | M30 series",
            "Zoom | One zoom range, 1X to 28X | Two cameras, WIDE and TELE",
            "Small view | Map or vision view | Map only",
            "Battery | One gauge | Two gauges, one for each battery",
            "IR button | Shows | Shows only if the aircraft has a thermal camera",
        )
        body("The dials of the controller are also different. See the Controller tab.")
        body("M30 series: these items are not yet tested on this aircraft. They can be " +
            "different from this guide.")
        bullet("The light and the speaker.")
        bullet("The Lights button.")
        bullet("The thermal colors.")
        bullet("Camera tilt speed and Obstacle avoidance in Pre-Flight Setup.")

        divider()
        body("If this guide does not agree with the aircraft, obey the aircraft. Then tell " +
            "the person who maintains the app.")
    }

    // ---------------------------------------------------------------- Setup: Aircraft

    private fun tabAircraft() {
        body("Pre-Flight Setup > Aircraft. Do this on the ground.")

        sub("Connected Aircraft")
        body("The first line shows which aircraft is connected. The app keeps one set of " +
            "these settings for each type of aircraft. A change for one type does not change " +
            "the other type. Stick mode is a setting of the controller, so it is the same " +
            "for all types.")

        sub("Aircraft Settings")
        bullet("Max altitude (ft): the highest altitude that the aircraft flies.")
        bullet("Max distance (ft): the aircraft stops at this distance and holds. It does " +
            "not come home by itself.")
        bullet("Return-home altitude (ft): set it below the Max altitude, and above the " +
            "highest obstacle between you and the aircraft.")
        body("An empty field keeps the value that is in the aircraft.")

        sub("Camera Tilt Speed")
        body("This sets how fast the camera tilts when you turn the dial: Normal or Precision.")

        sub("Stick Mode")
        body("This sets the function of the sticks. Mode 2 is the usual mode.")

        sub("If the Signal Is Lost")
        body("This sets what the aircraft does alone if it loses the signal from the " +
            "controller, or if the app stops in flight. Select Return Home.")

        sub("Obstacle Avoidance")
        body("The five boxes show the settings that are in the aircraft: ON, OFF or Not " +
            "available. You cannot change them here. To change a setting, use DJI Pilot 2 on " +
            "this controller.")
        body("\"Not available\" does not mean off. The aircraft did not answer, so the app " +
            "does not know. Check in DJI Pilot 2.")

        sub("Battery Levels")
        body("Battery Warning (%) is the level where the aircraft warns you. Battery Critical " +
            "(%) is the level where the aircraft lands. Lock battery levels prevents a change " +
            "by accident.")
        body("Some aircraft keep their own battery levels and refuse a change. If yours " +
            "refuses, the fields become read-only and show the levels that the aircraft " +
            "holds. Plan for those levels.")

        sub("Send the Settings")
        steps(
            "Type the values.",
            "Touch Apply Updated Settings to Aircraft.",
            "Read the line \"Aircraft:\" below each field.",
        )
        table(
            "Line | Meaning | Do this",
            "Green | The aircraft holds your value. | Nothing.",
            "Amber, DIFFERENT | The aircraft holds a different value. | Touch Apply again.",
            "No color | The field is empty. The line shows the value in the aircraft. | " +
                "Nothing.",
            "Dash | The app did not read the value from the aircraft. | Read the first " +
                "line of the screen. It shows if an aircraft is connected.",
        )
        body("The app also sends the settings each time the aircraft connects. It sends " +
            "Stick mode only when you touch Apply.")
    }

    // ---------------------------------------------------------------- Setup: Memory Card

    private fun tabMemoryCard() {
        body("Pre-Flight Setup > Memory Card.")
        body("This shows the memory card in the aircraft and its free space. To erase the " +
            "card:")
        steps(
            "Land the aircraft.",
            "Stop the recording.",
            "Touch Format Card.",
            "Read the message, then confirm.",
        )
        body("Format Card erases all data on the card.")
        body("If you cannot touch Format Card, the line below the button gives the cause, " +
            "for example \"No card\".")
    }

    // ---------------------------------------------------------------- Setup: Calibration

    private fun tabCalibration() {
        body("Pre-Flight Setup > Calibration. Calibrate the compass, the IMU and the gimbal of " +
            "the aircraft. Each card shows the state that the aircraft reports.")
        warn("Do a calibration on the ground only, with the motors off. The app refuses to " +
            "start one when the aircraft flies, the motors are on, or the app cannot read the " +
            "aircraft. The line below the button gives the cause.")

        sub("Compass")
        body("Do this when the State says \"Calibrate the compass.\" or the flight screen " +
            "shows a compass warning. Do it again at a new flight area far from the last one.")
        steps(
            "Land the aircraft. Stop the motors.",
            "Move away from metal, cars and buildings.",
            "Touch Calibrate Compass, then Start.",
            "Hold the aircraft level, 1 m above the ground. Turn it 360°.",
            "Point the nose down. Turn it 360°.",
        )
        body("The line below the button tells you each step. To stop, touch Stop.")

        sub("IMU")
        body("Do this when the State says \"Calibrate the IMU.\" It takes 5 to 10 minutes.")
        steps(
            "Put the aircraft on dry, level ground.",
            "Stop the motors. Do not move the aircraft.",
            "Touch Calibrate IMU, then Start.",
            "When the app tells you, turn the aircraft onto the next side.",
            "When it is done, restart the aircraft.",
        )
        note("You cannot stop the IMU calibration after it starts.")

        sub("Gimbal Auto")
        steps(
            "Put the aircraft on level ground. Remove the gimbal cover.",
            "Stop the motors.",
            "Touch Calibrate Gimbal, then Start.",
            "Do not move the aircraft until the line says \"Gimbal calibrated.\"",
        )

        sub("Gimbal Adjust")
        body("Use this when the horizon in the video is not level. The card shows the live " +
            "video with a level line.")
        steps(
            "Point the camera at the horizon.",
            "Touch − or + until the horizon is level with the line.",
            "Touch Reset All to go back to zero.",
        )
        body("Each touch moves 0.1°. The total is ±10° at most.")
        body("A card that this aircraft cannot do is not shown.")
    }

    // ---------------------------------------------------------------- Setup: TAK

    private fun tabTak() {
        body("Pre-Flight Setup > TAK. The first lines show who you are connected as, which " +
            "channels are active, and where the live-video link goes.")

        sub("Connect")
        steps(
            "Type the Server host and the two ports.",
            "Type your Username and your Password.",
            "Type the Aircraft callsign.",
            "Touch Enroll & Connect.",
        )
        body("To see the password that you typed, touch the eye at the end of the field.")

        sub("Aircraft Callsign")
        body("The callsign takes letters, digits, - and _ only. Do not use spaces. The " +
            "callsign is also the video Broadcast ID, unless you set a different one.")
        body("To change the callsign while you are connected:")
        steps(
            "Type the new callsign.",
            "Touch Enroll & Connect.",
        )
        body("You do not have to log out or type the password. The connection stops for a " +
            "moment and starts again with the new callsign. You cannot do this while the " +
            "aircraft flies or while LIVE is on.")

        sub("Lock Configuration")
        body("Lock configuration is at the right of the title. It prevents a change by " +
            "accident. To remove the lock in Elevated mode, turn on the switch and touch " +
            "Unlock. Basic mode removes the lock with one touch.")

        sub("My Channels")
        body("The TAK server holds the channels, not the app. A change applies immediately. " +
            "\"Rx Only\" gives you data but sends none.")
        body("The channels belong to your certificate, not to this controller. If two " +
            "controllers sign in as the same user, a change on one changes the other.")
        body("To change the channels in flight, touch and hold the TAK icon.")

        if (com.dji.sdk.sample.tak.AppMode.elevatedAccountAllowed(modePrefs())) {
        sub("Elevated Account")
        body("Elevated mode only. The Elevated account is the second TAK account of the " +
            "fleet. It is optional. Only the channel of this account gets the live-video " +
            "link. All other channels still get the position and the markers.")
        body("Elevated mode only. After Log Out, enroll the Elevated account again. If you " +
            "do not, the video link goes to every channel.")
        body("Elevated mode only. Clear the tick of a channel to remove it from this " +
            "account. The aircraft then does not go to that channel, and the server sends " +
            "no data from it. The app cannot ignore data by channel, because a message does " +
            "not say which channel it came from.")
        warn("Elevated mode only. Keep the tick of the video channel of the Elevated " +
            "account. Every controller shares this account. If you clear the tick, no " +
            "controller sends video to that channel until a person sets the tick again.")
        }
    }

    // ---------------------------------------------------------------- Setup: Video

    private fun tabVideo() {
        body("Pre-Flight Setup > Video. Optional. These settings do not start the video. Use " +
            "the LIVE button in flight.")

        sub("Stream Quality")
        body("Select Low, Standard or High. If the connection is weak, select Low. The lock " +
            "does not lock the Stream quality.")

        sub("Video Server")
        steps(
            "Type the Host and the login of the video server of your team.",
            "Select the Encoding H.264. More clients can show it.",
            "Select the Video Publish Protocol.",
            "Make sure that the port of that protocol is correct.",
        )
        table(
            "Protocol | Use it on",
            "RTSP | A reliable network. It gives the lowest delay.",
            "SRT | A less reliable network, for example a cellular network.",
        )
        body("The Broadcast ID takes letters, digits, - and _ only. If it is empty, it is " +
            "the aircraft callsign from the TAK group.")
        body("If your team cannot see the video and this screen shows no fault, select " +
            "H.264. A client that cannot show H.265 gives no error that you can see here.")

        sub("Lock Configuration")
        body("Lock configuration is at the right of the title. The eye at the end of a " +
            "password or passphrase field works only while the video settings are unlocked.")

        if (com.dji.sdk.sample.tak.AppMode.secondVideoServerAllowed(modePrefs())) {
            sub("Active Server")
            body("Elevated mode only. Active server selects Server 1 or Server 2. Each " +
                "server has its own address, login and encoding.")
        }
    }

    // ---------------------------------------------------------------- Setup: Map Data

    private fun tabMapData() {
        body("Pre-Flight Setup > Map Data. Do the downloads on Wi-Fi before you go.")

        sub("Terrain Elevation")
        body("Terrain data makes the markers more accurate and gives the true altitude above " +
            "the ground. Without it, the altitude is the height above your takeoff point.")
        steps(
            "Touch + Import Region.",
            "Select the .zip file of the area.",
        )
        body("Use one .zip file for each area. A second import of the same area replaces " +
            "the first.")

        sub("FAA Ceilings")
        body("With this data, the flight screen and the ENTER FLIGHT card show the FAA ceiling " +
            "at the position of the aircraft. The same download gets the airspace classes and " +
            "the segments, for the places where the FAA grid has no value. If the app shows " +
            "\"No airspace class data\", download the data again.")
        steps(
            "Touch Use My Location, or type the center of the area.",
            "Type the Radius (mi).",
            "Touch Download.",
        )
        body("This data is information from the FAA. Download it again to get the " +
            "current data.")

        sub("Map Display")
        body("This sets the small map on the flight screen: Street, Hybrid (satellite) or " +
            "Custom, a map of your team. It changes your map only, not the map of your team.")
        body("Street and Hybrid are saved when you touch them. For Custom:")
        steps(
            "Touch Custom.",
            "Type the address of your map server.",
            "Touch Save Map Address.",
        )

        sub("Offline Map")
        body("Offline Map saves the custom map of an area on the controller. The flight " +
            "screen then shows the map with no network.")
        steps(
            "Type a name for the area.",
            "Touch Use My Location, or type the center of the area.",
            "Type a radius of 15 miles or less.",
            "Touch Download Map.",
        )
        body("One download is 1 GB at most. Each area shows in a list with its name, its " +
            "radius and the date of the download. To remove one area, touch Delete. The " +
            "other areas stay.")
    }

    // ---------------------------------------------------------------- Setup: Speaker

    /** The AirData group of Pre-Flight. */
    private fun tabAirData() {
        body("This group sends the flight logs of this controller to one AirData account. " +
            "The app sends a flight log only when the motors are off and no flight is in " +
            "progress.")
        body("If the group shows the note \"Non-functional - Waiting for AirData App Key\", " +
            "the upload does not work yet in this build of the app. You can type the token " +
            "and set the switch: the app keeps them. Until the upload works, send the flight " +
            "logs by hand: see the Flight Records tab.")
        sub("Set up the upload")
        steps(
            "Sign in at airdata.com. Go to My Account, then Auto Upload Token. The token " +
                "has 10 characters and starts with HD.",
            "In Pre-Flight Setup, open AirData. Type the token in AirData Upload Token.",
            "Read the line below the token. \"AirData accepted the token.\" shows that the " +
                "token is correct.",
            "Set Upload Automatically to on, if you want the app to send each new flight.",
        )
        body("All flights from this controller go to the account of this token.")
        sub("Upload Automatically")
        body("When the switch is on, the app sends each flight that starts after you set " +
            "the switch to on. It does not send older flights. The upload starts 60 seconds " +
            "after the flight log closes, so that you have time to start the next flight. " +
            "If the motors start in that time, the flight log goes after the next flight.")
        body("If the controller has no internet, or you turn it off, the flight log waits. " +
            "It goes when you next open the app with internet, also weeks later.")
        sub("Flight Logs")
        body("The list shows the newest 50 flight logs, with the start time in UTC, the " +
            "size and the state.")
        table(
            "State | Meaning",
            "Waiting | The flight log is in the queue.",
            "Uploaded | AirData has the flight log.",
            "Do not upload | You took the flight log out of the queue.",
            "Failed | The last upload did not succeed. The line gives the reason. The app " +
                "tries again at the next upload.",
        )
        body("To keep a flight off AirData, clear its Upload check box. To put it back in " +
            "the queue, set the check box again.")
        sub("Upload Flight Logs Now")
        body("The button sends each flight log that waits, the oldest first. It also sends " +
            "flights from before you set the switch to on. The button is not available with " +
            "no token, with no internet, or while the motors are on.")
        sub("Lock configuration")
        body("The lock prevents a change to the token, the switch and the Upload check " +
            "boxes. The Upload Flight Logs Now button works when the group is locked.")
        note("If a flight starts during an upload, the upload stops. The flight log stays " +
            "in the queue.")
    }

    private fun tabSpeaker() {
        body("Pre-Flight Setup > Speaker. The aircraft can play three messages in flight. " +
            "The aircraft has no messages until you record them.")

        sub("Record a Message")
        steps(
            "Type a short name. The name shows on the button of the message in flight.",
            "Touch Record.",
            "Speak. Keep the message short.",
            "Touch Stop.",
            "Touch Play on Aircraft. The app sends the message to the aircraft and plays it.",
        )

        sub("Copy a Message")
        body("Export file and Import file copy a message to a different controller.")

        sub("Play a Message in Flight")
        body("Open the accessory panel. See the Controller tab.")
    }

    // ---------------------------------------------------------------- Setup: Application Mode

    // In BOTH modes: the control exists in both, and the "Elevated mode only" lines need
    // something to refer to.
    private fun tabApplicationMode() {
        table(
            "Function | Elevated | Basic",
            "TAK accounts | Two | One",
            "Video servers | Two | One",
            "Broadcast Override | Yes | No",
            "Confirmation for the locks | Yes | No",
        )
        body("In Basic mode, every active channel gets the aircraft and, when a video " +
            "address is on, its video link.")

        sub("Change Mode")
        steps(
            "Land the aircraft and stop LIVE.",
            "Touch Change Mode.",
            "Read who will receive the aircraft after the change.",
            "Turn on the switch, then touch Change Mode.",
        )
        body("A change asks you to confirm in the two directions.")
    }

    // ---------------------------------------------------------------- Flight: Flight Screen

    private fun tabFlightScreen() {
        body("The live camera image fills the screen. The status icons are at the top left. " +
            "The action buttons are in a column below them. The readout is at the right " +
            "side, and the small map is at the bottom right. Warnings show at the bottom " +
            "left.")

        sub("Status Icons")

        entry(
            listOf(icon(R.drawable.ic_menu) to "Menu"),
            "Menu",
            "Closes the flight screen and shows Home. The aircraft continues to fly and " +
                "stays connected to TAK.",
        )

        entry(
            listOf(
                takBadge(connected = true) to "Connected",
                takBadge(connected = false) to "Not connected",
            ),
            "TAK Connection",
            "Green: your aircraft is on the TAK map of your team. Red: it is not. You can " +
                "fly, but your team cannot see the aircraft.\n\n" +
                "Touch: connect or disconnect.\n" +
                "Touch and hold: the TAK channels. If they are locked, touch Unlock. In " +
                "Elevated mode, turn on the switch and touch Unlock again.",
        )

        entry(
            listOf(
                battery(85) to "85%",
                battery(24) to "24%",
                battery(9) to "9%",
            ),
            "Battery",
            "The charge in the battery of the aircraft. Green: more than 30%. Yellow: 16% " +
                "to 30%. Red: 15% or less. Land the aircraft when the ring is yellow. Do " +
                "not wait for red.\n\n" +
                "M30 series: there are two gauges, one for each battery. A dash means that " +
                "the battery is not there.",
        )

        entry(
            listOf(
                signal(90) to "Strong",
                signal(60) to "Medium",
                signal(20) to "Weak",
            ),
            "Controller Signal",
            "The strength of the signal between the controller and the aircraft. One yellow " +
                "bar: the signal is weak. Red with no bars: you can lose the signal. If the " +
                "bars decrease, fly the aircraft nearer or lift the controller.",
        )

        entry(
            listOf(
                gps(hasFix = true) to "Position",
                gps(hasFix = false) to "No position",
            ),
            "GPS Satellites",
            "The quantity of satellites that the aircraft receives. Green: the aircraft has " +
                "its position. Wait for green before you take off. Without a position the " +
                "aircraft cannot hold its position, set a home point, or come home.",
        )

        entry(
            listOf(
                image(R.drawable.ic_rth_home_set) to "Home set",
                image(R.drawable.ic_rth) to "No home",
            ),
            "Return to Home",
            "The house is green when the home point is set.\n\n" +
                "Touch: sends the aircraft home. The app asks you to confirm.\n" +
                "Touch and hold: the Return to Home menu.\n\n" +
                "Cancel Return shows only while the aircraft returns. It stops the return " +
                "immediately and gives you the sticks. The app does not ask you to confirm. " +
                "The app tells you if the return did not stop.\n\n" +
                "Reset Home Point moves the home point to your position. Use it if you " +
                "moved away from the takeoff point. The app asks you to confirm.",
        )

        sub("Readout")

        entry(
            emptyList(),
            "Exposure Slider",
            "At the top right. Makes the image brighter or darker. Use it when the " +
                "automatic exposure is not correct, for example a dark object against snow.",
        )

        entry(
            emptyList(),
            "Clock",
            "Below the slider. The time of the controller. Use it to give a time to your " +
                "team.",
        )

        entry(
            emptyList(),
            "Aircraft Data",
            "Three lines: the callsign and speed, the height above the ground and above sea " +
                "level, then the latitude and longitude.\n\n" +
                "GIMBAL shows the camera angle, in the color of the crosshair ring. PAN " +
                "shows the direction of the camera from the nose of the aircraft.\n\n" +
                "AGL is the true height above the ground and needs terrain data. Without " +
                "it, ALT shows: the height above your takeoff point. MSL is the height " +
                "above sea level, which airspace limits use.",
        )

        entry(
            emptyList(),
            "RTH and HOME Lines",
            "RTH is the return altitude that the aircraft holds now. Two dashes mean that " +
                "the app does not know it, not that it is zero. HOME is the distance and " +
                "direction to the home point, in degrees true.\n\n" +
                "RTH shows the aircraft, not what you typed in Pre-Flight Setup. If the two " +
                "are different, send the settings again with Apply.",
        )

        entry(
            emptyList(),
            "FAA Ceiling Line",
            "The airspace at the position of the aircraft, in one form: the class, then SEG " +
                "when the aircraft is in a segment, then the height. Example: " +
                "Class D - SEG - 200 ft AGL. The height is the FAA grid value. With no FAA " +
                "grid value it is the usual 400 ft limit. The line becomes red if you fly " +
                "above the height. It shows AGL, thus compare it with the AGL line and not " +
                "MSL.\n\n" +
                "Red \"No Grid\": Class B, C, D or a Class E surface area with no grid " +
                "value. You must have an authorization there.\n" +
                "Yellow \"Approaching Class B 3000 ft MSL\": controlled airspace starts at " +
                "that height above sea level, and the aircraft is less than 100 ft below " +
                "it. The line flashes three times. If you climb into that airspace, the " +
                "line becomes red and shows its class.\n" +
                "FAA — No Class Data: download the FAA data again in Pre-Flight Setup.\n" +
                "Yellow \"No Data Here\": you flew out of the area that you downloaded.",
        )

        sub("Map")

        entry(
            emptyList(),
            "Map",
            "North is at the top and the aircraft is in the center. The red line goes from " +
                "the home point to the aircraft. Touch a marker of your team to remove it " +
                "from your map only.\n\n" +
                "The button at the bottom left gives two zoom levels: WIDE is the full " +
                "distance that you can fly, NEAR shows more detail. Touch the map two times " +
                "to make it large, and again to make it small.\n\n" +
                "Map data: OpenStreetMap contributors. Satellite images: Esri World Imagery.",
        )

        entry(
            emptyList(),
            "System Resources",
            "Off unless you set it to on in Debug Log. It shows the memory of the " +
                "controller (SYS) and of the app (APP), the load (CPU) and the quantity of " +
                "TAK contacts (TAK).\n\n" +
                "Watch TAK: it must go up and down with the persons and aircraft near you. " +
                "If it only goes up during a flight, report it.",
        )
    }

    // ---------------------------------------------------------------- Flight: Action Buttons

    private fun tabActionButtons() {
        body("The action buttons are in a column at the left of the flight screen. The " +
            "marker button and the AR button are in the Markers tab.")

        entry(
            listOf(zoomPill("1X") to "Normal", zoomPill("2X") to "2X view"),
            "Zoom",
            "Your team sees the same view in the video. To zoom, turn a dial of the " +
                "controller. See the Controller tab.\n\n" +
                "Matrice 4 series: the zoom button shows the zoom, for example 4.6X. Touch " +
                "it to go back to 1X.\n\n" +
                "M30 series: the zoom button shows the camera, WIDE or TELE. Touch it to " +
                "change the camera.\n\n" +
                "The zoom is not available while the thermal camera is on. On the M30 " +
                "series the button then shows N/A.\n\n" +
                "The markers and the camera point stay accurate at each zoom. But small " +
                "movements of the aircraft become large. Hold the aircraft steady before " +
                "you put a marker.",
        )

        entry(
            listOf(irPill(on = false) to "Off", irPill(on = true) to "On"),
            "IR: Thermal Camera",
            "Touch to change between the usual camera and the thermal camera. The button is " +
                "green when the thermal camera is on. The button does not show if the " +
                "aircraft has no thermal camera.\n\n" +
                "When the thermal camera is on, a color button shows in the column at the " +
                "right. Touch it to change the colors: white hot, black hot, ironbow.",
        )

        entry(
            // Order: on, off, then not known.
            listOf(
                lightsPill(true) to "Lights on",
                lightsPill(false) to "Lights off",
                lightsPill(null) to "Not known",
            ),
            "Lights: Motor Lights and Beacon",
            "Touch: turns the lights at the motors on or off. This includes the red and " +
                "green lights that show the status of the aircraft.\n" +
                "Touch and hold: turns the beacon on or off. A message tells you which.\n\n" +
                "The button shows what the aircraft reports, not what you asked for. If the " +
                "aircraft refuses, a message tells you and the button does not change. " +
                "Amber means that the aircraft did not answer yet. Do not read it as off.",
        )

        entry(
            listOf(
                live(LiveToggleView.State.OFF) to "Off",
                live(LiveToggleView.State.LIVE) to "Video on",
                live(LiveToggleView.State.RECONNECTING) to "Connects again",
            ),
            "LIVE: Video to Your Team",
            "Touch: starts and stops the live video to the video server of your team. Set " +
                "the server in Pre-Flight Setup first.\n" +
                "Touch and hold: the video quality. If the stream is on, the new quality " +
                "applies immediately.\n\n" +
                "A yellow button that flashes shows that the connection stopped and the app " +
                "tries again. Do not touch it. If you touch it, the app does not try again.",
        )

        // Its OWN predicate, not elevatedAccountAllowed: gating this on the
        // Elevated predicate works only while every predicate happens to agree.
        if (com.dji.sdk.sample.tak.AppMode.emergencyBroadcastAllowed(modePrefs())) {
        entry(
            emptyList(),
            "Broadcast Override",
            "Elevated mode only. Every channel gets the live-video link for 15 minutes.\n\n" +
                "To start: touch and hold LIVE, then touch Start Broadcast Override.\n" +
                "To add 15 minutes: touch the notice at the top of the flight screen.\n" +
                "To stop: touch and hold the notice.\n\n" +
                "The aircraft marker carries the link, thus the aircraft must have a GPS " +
                "position. Each start, renew and stop goes in the flight record.",
        )
        }

        entry(
            listOf(
                rec(recording = false) to "Off",
                rec(recording = true) to "Records",
            ),
            "REC: Record to the Aircraft",
            "Records video to the card in the aircraft, independently of the live video. " +
                "The card keeps the full quality. The live video to your team is lower.\n\n" +
                "REC records from each camera mode. If the camera is in the photo mode, the " +
                "app changes it to video, then starts. The button is red while the camera " +
                "records.\n\n" +
                "If the recording does not start, a message tells you the cause, for " +
                "example that there is no card.",
        )

        entry(
            emptyList(),
            "Camera Mode Switch",
            "A small switch below the EV slider shows what the camera saves: video at the " +
                "left, photos at the right. The white knob is on the mode that the aircraft " +
                "reports.\n\n" +
                "Touch the other side to change the mode. This takes no picture and starts " +
                "no recording.\n\n" +
                "The two sides are amber until the camera answers. Do not read amber as a " +
                "mode.",
            caveats = listOf(
                "The switch does not move while the camera records. Stop the recording first.",
            ),
        )

        entry(
            // No icon: this is a HIDDEN GESTURE, not a button. Field Guide rule: document the
            // invisible, don't draw a control the screen never shows.
            emptyList(),
            "Video Re-Sync",
            "If blocks or marks show in the image, touch and hold the video image. The " +
                "image becomes correct in a few seconds. This changes your image only.",
        )
    }

    // ---------------------------------------------------------------- Flight: Markers

    private fun tabMarkers() {
        body("A marker goes to the point at the center of the image. Point the camera at " +
            "the target first.")

        entry(
            emptyList(),
            "Crosshair",
            "The center of the image, and where a marker goes. The color of the ring shows " +
                "the accuracy at the camera angle.\n\n" +
                "With terrain data:\n" +
                "Green: 25° down or more. The error is about 10 ft.\n" +
                "Yellow: 10° to 25° down. The error is about 50 ft.\n\n" +
                "Without terrain data:\n" +
                "Green: 30° down or more. The error is about 50 ft.\n" +
                "Yellow: 15° to 30° down. The error is about 100 ft.\n\n" +
                "Red: less than the yellow angle. The app does not put a marker. Point the " +
                "camera down more, or fly nearer.\n\n" +
                "These values need a good GPS position. Outside your terrain data, the ring " +
                "changes to the angles without terrain data. A marker near the edge of the " +
                "image is less accurate than one in the center.",
        )

        entry(
            emptyList(),
            "Quick Marker",
            "Touch the crosshair. The app puts a marker immediately, with no questions. The " +
                "marker keeps one short name, one letter and three digits, that belongs to " +
                "this controller.\n\n" +
                "There is only one quick marker. Each new touch moves it to the new point, " +
                "on the screens of all your team. Use it to show your team what you look " +
                "at now.",
        )

        entry(
            emptyList(),
            "Static Marker",
            "Touch and hold the crosshair, then select the type: Unknown, Hostile, " +
                "Friendly or Neutral. The app puts a static marker where the crosshair was " +
                "when you started to hold, and sends it. Cancel puts no marker. This marker " +
                "does not move. A second touch and hold puts a second " +
                "marker. The name is the callsign of the aircraft and a number, for example " +
                "UAS-ALPHA-P7.\n\n" +
                "Use it to keep a record of a position.",
        )

        entry(
            listOf(image(R.drawable.ic_drop_pin) to "Marker"),
            "Marker Button",
            "Touch: puts a marker at the center of the image. Then select the type and " +
                "type a name.\n" +
                "Touch and hold: the Markers list.\n\n" +
                "In the list, touch rows to select them. Then Re-send or Delete all of " +
                "them at one time. Touch and hold one row to change your own marker, or to " +
                "send a marker of your team again.\n\n" +
                "The app does not put a marker in these conditions:\n" +
                "- The crosshair ring is red.\n" +
                "- The aircraft has no GPS position.\n" +
                "- The aircraft is less than 25 ft above the ground.\n\n" +
                "Point the camera down more, or climb.",
            listOf(
                "Delete removes a marker from this aircraft only. It stays on the screens " +
                    "of your team for about 3 days.",
                "A marker that you dropped goes from your map and from the screens of your " +
                    "team at the same time: 3 days after you last sent it. If you move it, " +
                    "rename it or send it again, the 3 days start again.",
            ),
        )

        entry(
            listOf(arPill(on = false) to "Off", arPill(on = true) to "On"),
            "AR: Markers on the Video",
            "Draws the markers on the live image near their positions. The button is green " +
                "when AR is on. AR is on when you open the flight screen. A marker outside " +
                "the image shows as an arrow at the edge: turn the camera that way.\n\n" +
                "Touch and hold: select what the app draws, set the air-traffic range, and " +
                "open Calibrate FOV or Aim Offsets. Air traffic positions can be about ten " +
                "seconds old.\n\n" +
                "Calibrate FOV changes how wide the app thinks the camera sees. Adjust it " +
                "against an object near the top or bottom edge of the image.",
            listOf(
                "The AR view is not accurate for a point. It shows the general area of a " +
                    "marker. Do not use it to choose between objects that are close " +
                    "together, such as one house in a row of houses.",
            ),
            anchor = ANCHOR_AR,
        )

        sub("Aim Offsets")
        body("If the aim of the camera has a small error, all the markers go to a position " +
            "that is not correct, in the same direction. Aim Offsets corrects this. The " +
            "error belongs to the aircraft, not to the app.")
        body("Do this one time for each aircraft. Do it again after a hard landing, after a " +
            "repair of the gimbal or the camera, or when you use a different aircraft.")
        body("You need a second device with iTAK, ATAK, TAK Aware or CloudTAK that can see " +
            "the markers of the aircraft.")
        steps(
            "Select a target that you see clearly in the video and can find on the map of " +
                "the second device. A mark on a road or a corner of a building is good.",
            "Point the camera about 25 degrees down, with the crosshair on the target. Do " +
                "not point it straight down: the error does not show there.",
            "On the second device, find the camera point of the aircraft. Its name ends " +
                "with \"-SPI\".",
            "Touch and hold the AR button, then touch Aim Offsets.",
            "Change one control at a time. The point moves a few seconds after each change.",
            "Stop when the point is on the target.",
        )
    }

    // ---------------------------------------------------------------- Flight: Controller

    private fun tabController() {
        body("Small labels at the left edge of the screen show the function of L1, L2 and " +
            "L3.")

        sub("Buttons and Dials")
        table(
            "Control | Function",
            "L1 | Press: the quick marker. Press and hold: a new static marker (select the type).",
            "L2 | Opens and closes the accessory panel. No button on the screen does this.",
            "L3 | Changes between the usual camera and the thermal camera.",
            "C1 | The same as L3.",
            "C2 | Matrice 4 series: puts the camera tilt level. M30 series: centers the camera pan.",
            "C3 | No function.",
            "R1 | Hold to speak through the aircraft.",
            "R3 | Matrice 4 series: changes the small view between the map and the vision " +
                "view. M30 series: no function.",
            "Left dial | Tilts the camera.",
            "Right dial | Matrice 4 series: zoom, from 1X to 28X. M30 series: turns the " +
                "camera left and right.",
            "C4 dial | M30 series: zooms the TELE camera.",
            "Shutter button | Half way: focus. Fully: takes a picture.",
            "Record button | Starts and stops the recording, the same as REC.",
        )

        sub("Shutter Button")
        body("The shutter button is at the top right of the controller. The screen shows " +
            "PHOTO SAVED when the picture is on the card. The camera changes to the photo " +
            "mode and stays there.")
        body("A picture that you take while the camera records is a frame of the video. The " +
            "recording continues.")

        sub("Vision View (R3)")
        body("Matrice 4 series only. The aircraft has cameras that look for obstacles. R3 " +
            "shows what they see, in the small view at the bottom right, in place of the " +
            "map. Press R3 again to get the map back.")
        body("The image is gray and very wide. This is normal. The view changes by itself " +
            "to look the way the aircraft moves. Use it to see what is beside and behind " +
            "the aircraft.")
        body("The view is empty until the aircraft is in the air. The obstacle cameras do " +
            "not send an image on the ground.")

        sub("Accessory Panel (L2)")
        body("The panel controls the light and the speaker on the aircraft. Press L2 to " +
            "open it and L2 again to close it. The panel shows only the parts that answer. " +
            "If the light is not fitted, there is no light section.")
        body("The light and the speaker are tested on the Matrice 4 series only. On the " +
            "M30 series they can be different from this guide.")
        table(
            "Color of a button | Meaning",
            "Green | The function is on.",
            "Gray | The function is off.",
            "Amber | The aircraft did not answer yet, or a message goes to the aircraft.",
        )

        sub("Light")
        body("Touch LOW, HIGH or STROBE to set the light. Touch the same button again to " +
            "turn the light off. STROBE always flashes at full brightness.")
        body("On the ground the aircraft limits the light to 40 percent. HIGH gives full " +
            "brightness only when the aircraft is in the air.")
        warn("Fly with more care while the light is on, and keep more distance from " +
            "obstacles. The light stops the obstacle sensors. When the light is on, the " +
            "aircraft cannot see obstacles. The aircraft gives a caution when this occurs.")

        sub("Speaker Messages")
        body("Touch a message button to send that message to the aircraft and play it. " +
            "Touch the same button again to stop it. The aircraft speaks about one second " +
            "after you touch. A slider sets the volume.")
        body("REPEAT ×3 sends the next message three times, with 30 seconds between each " +
            "one. The button counts down to the next one.")
        body("A message continues if you close the panel. The L2 label at the left of the " +
            "screen shows what the aircraft does: green ON AIR means that the aircraft " +
            "makes sound now. Touch the label to open the panel and stop the message.")

        sub("Hold to Talk")
        steps(
            "Hold R1 on the controller.",
            "Wait for green ON AIR. This takes about one and a half seconds.",
            "Speak into the controller.",
            "Release R1.",
        )
        body("Your words before green do not go out. After you release, the button shows " +
            "FINISHING for about two seconds while the aircraft says your last words.")
    }

    // ---------------------------------------------------------------- Flight: Warnings

    private fun tabWarnings() {
        entry(
            emptyList(),
            "Warning Box",
            "A box at the bottom left shows a warning. Red means act now. Amber means know " +
                "it. If the motors do not start, read this box first.\n\n" +
                "Most warnings come from the aircraft, in its own words. The app adds its " +
                "own for the return home, the battery, the limits, no home point and high " +
                "wind. The box shows the most important one, with a count if there " +
                "are more.\n\n" +
                "Touch the box to read all of them, the worst at the top. Touch the arrow " +
                "below the list to close it. Touch the X to hide this set of warnings. The " +
                "box comes back when the aircraft says something different.\n\n" +
                "DEBUG LOG ON is an amber warning from the app. The debug log writes to the " +
                "controller, and the screen can become less smooth. The X does not hide it. " +
                "Set the log to off on the Debug Log screen.",
            caveats = listOf(
                "An advisory that you hide with the X stays hidden for this flight. The " +
                    "aircraft sends some lines as advice, for example low light for the " +
                    "obstacle cameras at night. A real warning always comes back.",
            ),
        )

        entry(
            emptyList(),
            "Obstacle Distances",
            "A mark at the nearest edge of the video, with the distance in feet. A curved " +
                "line is an obstacle at that side. FWD is in front, REAR is behind. It " +
                "shows at about 39 ft in yellow, then red at 13 ft or less.",
            listOf(
                "An edge with no mark does not mean that the direction is clear. It can " +
                    "also mean that the aircraft has no sensor there. With no obstacle " +
                    "sensors this display always stays empty.",
            ),
        )

        entry(
            emptyList(),
            "Antenna Aim",
            "An arc at the bottom center shows where the aircraft is, relative to where the " +
                "controller points. The antennas of the controller are directional. The " +
                "signal is strongest when they face the aircraft.\n\n" +
                "If you cannot see the aircraft, turn your body until the marker is at the " +
                "top of the arc. Green means near enough.\n\n" +
                "A red arc means that the compass of the controller is not reliable. This " +
                "occurs in a vehicle and near steel. Do not use the arc while it is red. " +
                "Move away from the vehicle.\n\n" +
                "The arc shows only when the controller has a compass direction and the two " +
                "positions are known.",
        )
    }

    // ---------------------------------------------------------------- Help: Troubleshooting

    // ⚠ EVERY ROW REPEATS A FACT FROM ANOTHER TAB. Add no advice here that the tab of the
    // control does not give: a row that says more than its tab is a second source of truth.
    private fun tabTroubleshooting() {
        sub("Before the Flight")
        table(
            "What you see | What to do",
            "The line \"Aircraft:\" shows DIFFERENT. | Touch Apply Updated Settings to " +
                "Aircraft.",
            "The battery fields are read-only. | The aircraft keeps its own battery levels. " +
                "Plan for those levels.",
            "Obstacle avoidance shows Not available. | The app does not know the setting. " +
                "Check it in DJI Pilot 2.",
            "You cannot touch Format Card. | Read the line below the button. It gives the " +
                "cause.",
            "The GPS icon is not green. | Wait. Do not take off without a position.",
            "The motors do not start. | Read the warning box at the bottom left.",
            "The vision view is empty on the ground. | This is correct. It shows in the air.",
        )

        sub("TAK and Video")
        table(
            "What you see | What to do",
            "The TAK icon is red. | Your team cannot see the aircraft. Touch the TAK icon " +
                "to connect. The aircraft still flies correctly.",
            "Your team cannot see the video, and LIVE shows no fault. | In Pre-Flight Setup " +
                "> Video, select the Encoding H.264.",
            "LIVE is yellow and flashes. | The app connects again. Do not touch LIVE.",
            "Blocks or marks show in the video image. | Touch and hold the video image.",
            "REC does not start. | Read the message. It tells you the cause.",
        )

        sub("Flight Screen")
        table(
            "What you see | What to do",
            "A button is amber. | The aircraft did not answer yet. Do not read it as off.",
            "The FAA line shows \"No Data Here\". | You flew out of the area that you " +
                "downloaded.",
        )

        sub("Markers")
        table(
            "What you see | What to do",
            "The app does not put a marker. | Point the camera down more, or climb. The " +
                "aircraft must have a GPS position.",
            "All markers are wrong in the same direction. | Do the Aim Offsets procedure in " +
                "the Markers tab.",
        )

        sub("Light and Speaker")
        table(
            "What you see | What to do",
            "The accessory panel has no light section. | The light did not answer or is not " +
                "fitted.",
            "HIGH is not at full brightness. | On the ground the aircraft limits the light " +
                "to 40 percent.",
            "Your first words do not go out. | Wait for green ON AIR before you speak.",
            "The panel shows no messages. | Record them in Pre-Flight Setup > Speaker.",
        )
    }

    // ---------------------------------------------------------------- Help: Flight Records

    private fun tabFlightRecords() {
        body("The app records each flight automatically, with no switch and no TAK server. " +
            "The record starts when the motors start. It stops when the motors are off for " +
            "10 seconds.")
        body("Each flight makes one file in Downloads/TAKPilot2/flightLog on the controller. " +
            "The name of the file is the date and the time of the motor start, in UTC: " +
            "TAKPilot2_2026-01-01_12-00-00.csv. You can open the file in a spreadsheet.")
        body("The file gets a new row each time the aircraft sends new data, up to ten rows " +
            "each second. The file holds:")
        table(
            "Group | Contents",
            "Time | The time of each row, in UTC.",
            "Position | Latitude, longitude, height above the takeoff point, height above " +
                "sea level, speed, heading and the home point.",
            "Aircraft | Pitch and roll, the camera angles, the flight mode, motors on or " +
                "off, in the air or not, and the number of satellites.",
            "Camera | Each photo and the time that a video records.",
            "Battery | For each battery: percent, voltage, current, temperature, the cell " +
                "voltages, the serial number and the number of charge cycles.",
            "Signal | The control signal and the video signal, in percent, and the radio " +
                "channel.",
            "Events | Each flight mode change, each aircraft warning, and each start, " +
                "renewal and stop of a Broadcast Override.",
            "First row | The app version, the aircraft serial number and the aircraft type.",
        )
        body("Without a GPS position the position cells are empty. The app does not write " +
            "a false position.")
        body("If you go to Home, Pre-Flight Setup or the Field Guide while the motors run, " +
            "the record continues in the same file. The aircraft position continues to go " +
            "to your team. The live video stops until you start it again on the flight screen.")
        sub("Send a flight to AirData")
        body("The usual way is the AirData group of Pre-Flight Setup: the app sends the " +
            "flight logs itself. See the AirData tab.")
        body("The second way is by hand:")
        steps(
            "Connect the controller to a computer with a USB cable.",
            "Copy the file of the flight from Downloads/TAKPilot2/flightLog to the computer.",
            "Sign in at airdata.com and upload the file.",
        )
        body("A file with a name that ends in .part is a flight in progress. Do not copy " +
            "it. The app completes the file when the flight ends, or when the app starts " +
            "the next time.")
        body("The folder keeps about 300 MB, then deletes files: the uploaded files first, " +
            "then the oldest. To keep a " +
            "record, copy it to a different location.")
    }

    /** Action-bar back arrow behaves the same as the system back gesture. */
    override fun onStop() {
        super.onStop()
        // Opened from the flight screen, which kept the track and the video going behind this
        // screen. Leaving the APPLICATION from here (not Back) stops them, as leaving the
        // flight screen would. See TAKPilot2GoFlightActivity.feedsKeptForGuide.
        if (!isFinishing && !isChangingConfigurations &&
            TAKPilot2GoFlightActivity.feedsKeptForGuide) {
            TAKPilot2GoFlightActivity.feedsKeptForGuide = false
            TAKPilot2GoFlightActivity.stopFeeds("app left from the Field Guide")
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    // ------------------------------------------------------- content builders

    private fun title(text: String) = content.addView(TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE); textSize = 18f
        setTypeface(null, android.graphics.Typeface.BOLD)
    })

    private fun lede(text: String) = content.addView(TextView(this).apply {
        this.text = text
        setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_text_secondary)); textSize = 12f
        setPadding(0, dp(6), 0, dp(4))
    })

    /** The name of the tab, at its top. [showTab] calls this; a tab function does not. */
    private fun section(text: String) {
        content.addView(TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE); textSize = 15f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        })
    }

    private fun sub(text: String) = content.addView(TextView(this).apply {
        this.text = text
        setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_accent)); textSize = 12f
        setTypeface(null, android.graphics.Typeface.BOLD)
        letterSpacing = 0.03f
        setPadding(0, dp(12), 0, dp(4))
    })

    private fun body(text: String) = content.addView(TextView(this).apply {
        this.text = text
        setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_text_light)); textSize = 12f
        setLineSpacing(dp(3).toFloat(), 1f)
        setPadding(0, 0, 0, dp(8))
    })

    private fun bullet(text: String) = content.addView(TextView(this).apply {
        this.text = "•  $text"
        setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_text_light)); textSize = 12f
        setLineSpacing(dp(3).toFloat(), 1f)
        setPadding(dp(8), 0, 0, dp(6))
    })

    /** A numbered procedure: one instruction for each step, in the order the pilot does them. */
    private fun steps(vararg lines: String) {
        for ((i, line) in lines.withIndex()) {
            content.addView(TextView(this).apply {
                text = "${i + 1}.  $line"
                setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_text_light)); textSize = 12f
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(dp(8), 0, 0, dp(if (i == lines.lastIndex) 8 else 4))
            })
        }
    }

    /**
     * A small table. Each argument is one row and " | " divides its cells; the first row is
     * the heading. The first column is narrower than the others, because it holds a name.
     *
     * ⚠ PLAIN STRINGS ON PURPOSE, not a list of lists: the handout generator reads the
     * arguments as text and splits them the same way.
     */
    private fun table(vararg rows: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(applicationContext, R.color.tp_surface_guide))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
                topMargin = dp(2); bottomMargin = dp(10)
            }
        }
        for ((r, row) in rows.withIndex()) {
            if (r > 0) box.addView(View(this).apply {
                setBackgroundColor(ContextCompat.getColor(applicationContext, R.color.tp_border))
                layoutParams = LinearLayout.LayoutParams(MATCH, dp(1))
            })
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(10), dp(7), dp(10), dp(7))
            }
            for ((c, cell) in row.split(" | ").withIndex()) {
                line.addView(TextView(this).apply {
                    text = cell
                    textSize = 11f
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setTextColor(if (r == 0) Color.WHITE
                        else ContextCompat.getColor(applicationContext, R.color.tp_text_light))
                    if (r == 0 || c == 0) setTypeface(null, android.graphics.Typeface.BOLD)
                    setPadding(0, 0, dp(10), 0)
                    layoutParams = LinearLayout.LayoutParams(0, WRAP, if (c == 0) 2f else 3f)
                })
            }
            box.addView(line)
        }
        content.addView(box)
    }

    /** Neutral aside — worth knowing, not a hazard. */
    private fun note(text: String) =
        calloutView(text, R.color.tp_accent, R.color.tp_surface_guide_note)

    /** Something that can bite you in the air or on the ground. */
    private fun warn(text: String) =
        calloutView(text, R.color.tp_btn_danger_dialog, R.color.tp_surface_guide_warn)

    /**
     * Callout row: a coloured tint bar against a low-saturation background of the same hue.
     *
     * Takes colour RESOURCES, not hex strings — a literal in Kotlin is easy to reach for and
     * easy to miss, which is why this file is inside the token rule.
     */
    private fun calloutView(text: String, @ColorRes barColor: Int, @ColorRes bgColor: Int) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(ContextCompat.getColor(applicationContext, bgColor))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
                topMargin = dp(4); bottomMargin = dp(10)
            }
        }
        row.addView(View(this).apply {
            setBackgroundColor(ContextCompat.getColor(applicationContext, barColor))
            layoutParams = LinearLayout.LayoutParams(dp(3), MATCH)
        })
        row.addView(TextView(this).apply {
            this.text = text
            setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_text_dim)); textSize = 11f
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        })
        content.addView(row)
    }

    private fun divider() = content.addView(View(this).apply {
        setBackgroundColor(ContextCompat.getColor(applicationContext, R.color.tp_border))
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(1)).apply {
            topMargin = dp(20); bottomMargin = dp(12)
        }
    })

    private fun spacer(heightDp: Int) = content.addView(View(this).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(heightDp))
    })

    /**
     * One control: its icon in each state worth recognising, its name, what it does, and any
     * caveats. [icons] may be empty for parts of the screen that aren't a button.
     */
    /**
     * Jumps to the entry tagged [anchor], for a deep link from elsewhere in the app.
     *
     * Posted rather than called directly: the guide is built in onCreate and nothing has been
     * measured or laid out yet, so the card's y position is still 0 and an immediate scroll
     * would silently do nothing. Runs after the first layout pass instead.
     *
     * Fails OPEN — an absent or unrecognised anchor leaves the guide at the top, which is what
     * a reader wants if a link ever goes stale.
     */
    private fun scrollToAnchor(anchor: String?) {
        if (anchor.isNullOrEmpty()) return
        val scroll = findViewById<android.widget.ScrollView>(R.id.fieldGuideScroll) ?: return
        val target = content.findViewWithTag<View>(anchor)
        if (target == null) {
            AppLog.w(TAG, "field guide anchor '$anchor' not found — opening at the top")
            return
        }
        scroll.post {
            // Offset up a little so the reader lands with the entry's title in view, not with
            // the card's top edge flush against the action bar.
            scroll.scrollTo(0, (target.top - dp(12)).coerceAtLeast(0))
            AppLog.v(TAG, "field guide opened at '$anchor'")
        }
    }

    private fun entry(
        icons: List<Pair<View, String>>,
        name: String,
        what: String,
        caveats: List<String> = emptyList(),
        anchor: String? = null,
    ) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(applicationContext, R.color.tp_surface_guide))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) }
            // Deep-link target — see EXTRA_SCROLL_TO. A tag rather than a generated view id
            // because the whole guide is built in code and ids would have to be kept unique
            // by hand against a resource file that has no other reason to exist.
            if (anchor != null) tag = anchor
        }

        if (icons.isNotEmpty()) {
            val strip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    bottomMargin = dp(10)
                }
            }
            for ((view, caption) in icons) {
                val captionView = TextView(this@FieldGuideActivity).apply {
                    text = caption
                    setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_text_muted)); textSize = 11f
                    gravity = Gravity.CENTER
                    setSingleLine(true)
                    setPadding(0, dp(5), 0, 0)
                    layoutParams = LinearLayout.LayoutParams(WRAP, WRAP)
                }
                // Size the chip from the MEASURED caption rather than leaving it to wrap_content.
                // Letting the layout work it out doesn't survive here: the icon is a fixed-width
                // child, so the cell settles on the icon's width and a longer caption
                // ("Not connected") gets silently cut to something that reads as a different
                // state ("Not conn"). Measuring the text and flooring the chip to it is the only
                // version that can't clip.
                val captionWidth = captionView.paint.measureText(caption).toInt()
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    // Toolbar-dark chip behind each example: these icons are drawn to sit on
                    // the flight toolbar, and judging them against a lighter card would be
                    // misleading about how they actually read in the air.
                    setBackgroundColor(ContextCompat.getColor(applicationContext, R.color.tp_surface_guide_code))
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    minimumWidth = captionWidth + dp(20)
                    layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply {
                        rightMargin = dp(8)
                    }
                }
                cell.addView(view)
                cell.addView(captionView)
                strip.addView(cell)
            }
            card.addView(strip)
        }

        card.addView(TextView(this).apply {
            text = name
            setTextColor(Color.WHITE); textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(5))
        })
        card.addView(TextView(this).apply {
            text = what
            setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_text_light)); textSize = 11f
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        for (c in caveats) {
            card.addView(TextView(this).apply {
                text = "!  $c"
                setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_text_warn)); textSize = 12f
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(8), 0, 0)
            })
        }
        content.addView(card)
    }

    // ------------------------------------------------- live icon examples

    private fun iconParams(sizeDp: Int = 34) = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))

    private fun icon(res: Int) = image(res)

    private fun image(res: Int): View = ImageView(this).apply {
        setImageResource(res)
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = iconParams()
    }

    /** The TAK badge exactly as the toolbar builds it, dot tinted to the state described. */
    // Tokens from takpilot_colors.xml, not raw hex literals: colours come from the tokens, and
    // no new Color.parseColor call site is added.
    // Instance-level (not companion) because resolving a color token needs a Context.
    private val connectedGreen by lazy { ContextCompat.getColor(this, R.color.tp_state_go) }
    private val disconnectedRed by lazy { ContextCompat.getColor(this, R.color.tp_state_danger) }
    private val noFixGrey by lazy { ContextCompat.getColor(this, R.color.tp_text_secondary) }

    private fun takBadge(connected: Boolean): View {
        val frame = android.widget.FrameLayout(this).apply { layoutParams = iconParams() }
        frame.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_tak_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = android.widget.FrameLayout.LayoutParams(dp(34), dp(34))
        })
        frame.addView(ImageView(this).apply {
            setImageResource(R.drawable.bg_status_dot)
            setColorFilter(if (connected) connectedGreen else disconnectedRed)
            layoutParams = android.widget.FrameLayout.LayoutParams(dp(12), dp(12)).apply {
                gravity = Gravity.BOTTOM or Gravity.START
            }
        })
        return frame
    }

    private fun battery(pct: Int): View =
        BatteryGaugeView(this).apply { layoutParams = iconParams(); setPercent(pct) }

    private fun signal(pct: Int): View =
        SignalBarsView(this).apply { layoutParams = iconParams(); setPercent(pct) }

    private fun gps(hasFix: Boolean): View = ImageView(this).apply {
        setImageResource(R.drawable.ic_gps)
        setColorFilter(if (hasFix) connectedGreen else noFixGrey)
        layoutParams = iconParams()
    }

    private fun live(state: LiveToggleView.State): View =
        LiveToggleView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(66), dp(34))
            setState(state)
        }

    private fun rec(recording: Boolean): View =
        RecordToggleView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(66), dp(34))
            setRecording(recording)
        }

    private fun zoomPill(label: String): View = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.bg_zoom_pill)
        setTextColor(Color.WHITE); textSize = 12f
        setTypeface(null, android.graphics.Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(26))
    }

    /** The AR pill in either state, built from the same drawables and tints the flight screen's
     *  refreshArButton() uses, so an example here can't show a state the toolbar never renders. */
    private fun arPill(on: Boolean): View = TextView(this).apply {
        text = "AR"
        gravity = Gravity.CENTER
        setBackgroundResource(if (on) R.drawable.bg_pill_active else R.drawable.bg_zoom_pill)
        setTextColor(if (on) connectedGreen else Color.WHITE)
        alpha = if (on) 1f else 0.45f
        textSize = 12f
        setTypeface(null, android.graphics.Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(26))
    }

    /** The IR pill in either state, built from the same drawables and tints the flight screen's
     *  renderIrButtons() uses (same shape as arPill, no alpha dimming — renderIrButtons()
     *  doesn't dim the off state, unlike the AR pill). */
    private fun irPill(on: Boolean): View = TextView(this).apply {
        text = "IR"
        gravity = Gravity.CENTER
        setBackgroundResource(if (on) R.drawable.bg_pill_active else R.drawable.bg_zoom_pill)
        setTextColor(if (on) connectedGreen else Color.WHITE)
        textSize = 12f
        setTypeface(null, android.graphics.Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(26))
    }

    /**
     * The exterior-lights pill in all THREE of its states, built from the same drawables and the
     * same colours renderLightsButton() uses.
     *
     * The button says its state with COLOUR like the pills beside it, so
     * an icon-only legend (a bare icon at half alpha for unknown) would disagree with the
     * screen the pilot is holding — and the amber state is the reason this is worth a pill
     * rather than a tint: it is
     * the only control on the flight screen that can say "the aircraft has not answered", and a
     * pilot who has never been shown it has no way to read it at night.
     *
     * ⚠ The lit and unknown states share the PLAIN bulb and take a tint; the dark state keeps
     * the slashed bulb UNTINTED. See renderLightsButton() for why those two facts must stay
     * together.
     */
    private fun lightsPill(on: Boolean?): View = ImageView(this).apply {
        setImageResource(if (on == false) R.drawable.ic_led_off else R.drawable.ic_led_on)
        setBackgroundResource(when (on) {
            true -> R.drawable.bg_pill_active
            false -> R.drawable.bg_zoom_pill
            null -> R.drawable.bg_pill_unknown
        })
        imageTintList = when (on) {
            true -> androidx.core.content.ContextCompat.getColorStateList(
                this@FieldGuideActivity, R.color.tp_state_go)
            null -> androidx.core.content.ContextCompat.getColorStateList(
                this@FieldGuideActivity, R.color.tp_state_unknown)
            false -> null
        }
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(4), dp(4), dp(4), dp(4))
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(26))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {

        /**
         * Optional intent extra: open the guide scrolled to one entry rather than at the top.
         * Value is one of the ANCHOR_* constants, matched against the tag [entry] puts on its
         * card. An unknown or absent value opens at the top, which is the safe default — a
         * deep link that stops matching must not open a blank-looking screen.
         */
        const val EXTRA_SCROLL_TO = "scrollTo"

        /** Which tab is open: an index into [GuideTab]. See [showTab]. */
        private const val EXTRA_TAB = "guide_tab"

        /** The AR overlay entry, reached from the flight screen's AR menu. */
        const val ANCHOR_AR = "ar"

        /**
         * The tab that holds each anchor. A new ANCHOR_* constant gets its line here; one
         * with no line opens the guide on the tab in the intent, with no scroll.
         */
        private val ANCHOR_TABS = mapOf(ANCHOR_AR to GuideTab.MARKERS)

        /** Opens the guide at [anchor] (or the top if null). */
        @JvmStatic
        fun intent(context: android.content.Context, anchor: String? = null) =
            android.content.Intent(context, FieldGuideActivity::class.java).apply {
                if (anchor != null) putExtra(EXTRA_SCROLL_TO, anchor)
            }

        private const val TAG = "TP2Guide"
        private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
    }
}
