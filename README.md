# Birdify

Restores the classic Twitter branding in the X app (Android).

## What it changes

| Element           | Before        | After             |
| ----------------- | ------------- | ----------------- |
| Launcher icon     | black X       | blue bird         |
| App name          | "X"           | "Twitter"         |
| Splash screen     | black + X     | blue + bird       |
| Notification icon | X             | bird              |
| In-app X logo     | X             | blue bird         |
| Header logo       | animated X    | animated bird     |
| Dark mode         | lights out    | dim               |
| Wording           | Post / Repost | Tweet / Retweet   |
| Grok tab          | in the nav    | removed           |
| Grok post button  | on each post  | removed           |
| Grok prompts      | menu, posts   | removed           |
| Ads               | promoted      | removed           |
| Premium upsells   | throughout    | removed           |

## Requirements

- Android 12+
- Root: KernelSU, Magisk, or APatch
- [LSPosed](https://github.com/LSPosed/LSPosed) (or a fork such as [Vector](https://github.com/JingMatrix/Vector))

## Install

1. Download `birdify-ksu.zip` from the [Releases](https://github.com/lewisdoesstuff/birdify/releases) page.
2. Install it as a module in KernelSU (or Magisk).
3. Reboot.
4. Open LSPosed, enable **Birdify**, and set its scope to **X** (`com.twitter.android`).
5. Force-stop X.

The single zip installs both the resource overlay and the Xposed module.

## How it works

Birdify is two components bundled into one module:

- **Overlay** — a static Runtime Resource Overlay (RRO) placed in
  `system/product/overlay/`. It overrides X's resources directly, so the launcher
  icon, app name, splash, and notification icon change system-wide.
- **Xposed module** — a LSPosed module installed as a system app. It resolves X's
  icon resources by name and substitutes the bundled bird, serves an animated
  bird for the header logo, rewrites Post/Repost → Tweet/Retweet in the app's own
  strings, repaints the dark theme dim, removes Grok's entry points, drops
  ads, and turns off Premium upsells. The obfuscated members those hooks need are
  found on the device, so most X updates need no new release (see
  [Version support](#version-support)).

## Dark mode

This is the part that breaks most often, so it is written down in full.

X's settings offer only light and dark, and dark is the OLED black that used to
be called lights out. Up to 12.44, X still shipped the classic dim theme behind
a `STANDARD` / `DIM` / `LIGHTS_OUT` enum, and birdify only had to select it.
X 12.52 deleted it: the enum is down to `STANDARD` and `LIGHTS_OUT`, and no dim
palette is left in the app. Birdify now repaints the dark palettes itself
(`DimPalettes.kt`).

### The palettes

X's Compose UI takes its colours from two palettes. Each is a data class with
one light instance and one dark instance:

- **`HorizonThemeColors`**: the timeline, posts, menus and most screens.
- **`XColors`**: the design-system surfaces, such as the app bar, bottom nav
  and sheets.

Both classes print their names in `toString`, which is how they are found.
Where a palette carries an `isLight` boolean flag (`XColors`, and
`HorizonThemeColors` before X 12.54), `DimPalettes.kt` checks it directly;
where R8 drops `isLight` (`HorizonThemeColors` from X 12.54), it finds the
palette's background colour field by printing (`appBackground` or
`backgroundPrimary`) and checks whether that colour is dark. `DimPalettes.kt`
hooks both constructors. When a dark instance is built, it swaps each lights-out
grey for its dim equivalent in place, before anything reads the instance:

| Lights out | Dim       | Used for                                      |
| ---------- | --------- | --------------------------------------------- |
| `#030303`  | `#15202B` | app and cell background, `backgroundPrimary`  |
| `#141414`  | `#1C2C3C` | `backgroundSecondary`, `backgroundSheets`     |
| `#262626`  | `#22303C` | `backgroundTertiary`                          |
| `#242424`  | `#22303C` | the translucent glass behind the bars         |
| `#121314`  | `#192734` | highlighted cell                              |
| `#15181C`  | `#192734` | tombstone                                     |
| `#2F3336`  | `#38444D` | divider, border, tertiary                     |
| `#7C838A`  | `#8899A6` | secondary text                                |

Alpha is kept, so translucent colours stay translucent. Colours outside the
table, such as brand blue, text, scrims and `foregroundInverted`'s black, keep
X's values. Light instances are never touched. The swap is idempotent, so a
Kotlin `copy()` of an already dim instance comes out the same.

Compose packs an sRGB `Color` into a ULong with the ARGB in the high word and
zero below it, so field values are `argb shl 32` rather than plain
`0xAARRGGBB`. Colours in any other colour space set the low bits, and are left
alone.

### Why this is safe now

Earlier versions repainted X's main palette by field and broke on updates,
because the fields were shared between themes: in 12.41 the `#0F1419` birdify
repainted was both the dark ramp's base and light mode's text colour. Here the
unit is a whole palette instance that says it is dark, so nothing reaches
light mode. A grey X changes simply stays lights out.

### Checking it on a device

The module log should show `dim hook installed on HorizonThemeColors` and
`... on XColors`. With X in dark, it should then show `dark HorizonThemeColors
repainted dim` and `dark XColors repainted dim`.

## The bird's colour

X draws its logos through a composable that tints whatever vector it is given to
match the surrounding surface, so the substituted bird arrives black in light
mode and white in dark mode. `BirdTint.kt` names that composable and sets the
tint argument to Twitter blue.

The tint is a *defaulted* parameter, and the composable's last int is Compose's
default mask with one bit per parameter. While bit 3 is set the callee
substitutes `LocalContentColor` and discards the value passed in, so the bit has
to be cleared for the colour to take effect. Getting this wrong fails silently:
the hook reports success and the bird simply renders in the theme colour.

The composable is the one method with the signature
`(icon, contentDescription, Modifier, long tint, boolean, Composer, int, int)`,
where the icon wrapper is the class whose `toString` prints `Icon(drawableRes=`.
The wrapper's drawable id is the field that label prints, found by printing
(see [Fields found by printing](#fields-found-by-printing)).

## The header bird

The logo in the home header is not an icon but a Lottie animation,
`raw/x_refresh_logo.json`. It rests on frame 0 and is driven by frame number
when you pull to refresh: frames 0–100 follow the pull, 100–152 loop while
refreshing, and 152–189 play on release. `BirdRefresh.kt` resolves that resource
by name and serves `app/src/main/res/raw/bird_refresh.json` in its place.
That file keeps X's canvas, frame rate and frame ranges, so X's own code plays
the bird:

- **Pull:** the bird crouches, twitches its wing and springs into a hover.
- **Loop:** it flaps.
- **Release:** it shrinks into a loop-the-loop, drawing a trail behind it, then
  flies back up onto its perch.

From 12.52, X tints the whole animation to the theme's text colour, using a
Lottie colour filter whose key path is `**`, which reaches every layer. Lottie
asks its `KeyPath` class whether a key path matches each layer's name.
`BirdRefresh.kt` finds that class by its `toString` label, `KeyPath{keys=`, and
makes its layer tests refuse names starting `Birdify `. The bird's layers are
named `Birdify Bird` and `Birdify Trail`, so they keep their own Twitter blue,
and every other animation in X is tinted as before.

The JSON is generated by `tools/bird-refresh/gen.py` from the same path as
`bird_blue.xml`. Edit the generator rather than the JSON:

```sh
python3 tools/bird-refresh/gen.py app/src/main/res/raw/bird_refresh.json
```

## Feature switches

Much of what X shows is gated by server-controlled feature switches, read
through `com.x.featureswitches.FeatureSwitchesRepositoryImpl`. That class
keeps its real names through R8, so `Switches.kt` can answer chosen switches
with false without any obfuscated symbol. X reads a switch with either `get`,
which records an impression, or `peek`, which does not, so both are answered.

Every switch in its `OFF` table defaults to off in X's own code, so answering
false makes X behave as if the server had never turned the feature on:

- **Grok:** the nav tab and its badge, the Grok bot in the side menu, and the
  Imagine and "Download Grok" prompts on posts, media and the photo editor.
  Also Imagine's edit and make-video actions, Grok in the composer, and Grok
  photo editing on profiles. Grok's translations are left alone. From X 12.52.0 the tab badge, the bot
  switch and the photo editor's Imagine entry are gone; see Known gaps.
- **Programmatic ads:** the Google-served ads X places on the home timeline,
  under posts, in the video tab, on profiles and in Spotlight. X adds these
  itself, so they never reach the timeline item builder that `TimelineAds.kt`
  hooks.
- **Premium upsells:** the header's Upgrade pill, the paywall on launch, the
  drawer's cards, discount and offer pills, the profile cards, the composer
  prompts (including 4K uploads), the Highlights and dismiss-ad prompts in a
  post's menu, and "Boost this post".

`resync.sh` reads the table from `Switches.kt` and checks that each key still
exists in X. A missing key is a warning rather than a failure, since X retires
experiments often. Retired keys stay in the table for older X builds, and a
comment beside each replacement names the build it arrived in. The module log names each switch the first time it is
answered.

To find candidates, turn on `SwitchLog.kt` by creating its flag file, then
restart X:

```sh
adb shell su -c 'touch /data/data/com.twitter.android/cache/birdify-switch-log'
```

While the flag exists it writes two files to that directory.
`switches.tsv` lists each switch X reads, with its type, value, default and
the code that read it. `switches-all.tsv` holds every key and value in the
store. Prefer switches that default to off, so answering false matches X's own
behaviour. Delete the flag to stop logging.

## Removing the Grok button on posts

The server marks each post that should offer "Explain this post with Grok". X
copies that mark onto the post's UI model (`AvailablePost`) as
`showAskGrokButton`, and `GrokButton.kt` clears it as each model is built. No
switch controls it.

The model and the field are both obfuscated. The model is the class whose
`toString` prints `AvailablePost(`, and the field is the boolean it prints
after `showAskGrokButton=`, found by printing.

### Fields found by printing

A Kotlin data class prints each property after its label, so a label names its
field. The bytecode no longer shows which is which, though: R8 moves runs of a
`toString`'s appends into shared helpers that take labels and values in
whatever order suits the helper. From X 12.44.0, pairing the n-th label with the
n-th field read gave `showAskGrokButton` a `List`.

`Targets.printedField` asks the `toString` instead. It allocates a blank
instance without running a constructor, sets one candidate field at a time, and
picks the field whose value appears after the label. The other fields stay
null, which avoids X's real instances throwing from `toString` on a function
reference that has lost its reflection metadata. This runs the first time each
hook fires, once X is up, because printing initialises the classes `toString`
uses.

## Removing ads

X builds each displayed timeline item either from a stored database row or, on
the fast For You network-page path introduced in X 12.54, directly from a
GraphQL fragment before writing to the database. Both functions already return
nothing for items they cannot show. Every ad carries promoted metadata
(`TimelinePromotedMetadata`), whether it is a promoted post, a promoted account
or an image ad. `TimelineAds.kt` hooks both builders and returns nothing for
any item that has some, so ads are removed before they are laid out and leave
no gap.

R8 renames both builders and the metadata class. The metadata class is the one
whose `toString` prints `TimelinePromotedMetadata(`. The stored-row builder is
the function taking a row and two `LinkedHashMap`s that constructs
`UrtTimelinePost` (the class printing `UrtTimelinePost(`), and the network
builder is the function taking `(item, user, long, String, hostingModule)` that
constructs `UrtTimelinePost`.

The hook logs each new kind of timeline item once, by class and model name.
That is how to identify any other card worth removing.

## The launch reveal

From X 12.44.0, X takes over the end of the system splash screen and draws its
own X logo, which zooms open to reveal the app. It covers the overlay's bird
after a moment. Two switches enable it, `app_launch_animated_launch_screen_enabled`
and `..._all_devices_enabled`, and `Switches.kt` answers both false. X copies
them into its preferences for the next cold start, so the reveal stops from the
second launch after the module takes effect, and the plain splash with the bird
fades out as before.

## Overlays spanning renames

X has renamed the resources it uses for the launcher icon and splash screen, so
the overlay declares every spelling it has used and lets whichever one exists on
the running build take effect. `overlay/target-aliases.txt` lists the groups, and
`resync.sh` requires at least one member of each group to still exist, so a
rename to a genuinely new name still fails the check.

## Building

Requires JDK 21 and the Android SDK (platform 35).

```sh
./release.sh
```

This builds both APKs and packages `birdify-ksu.zip`.

## Version support

X renumbers every resource ID on each release, and re-runs R8 with fresh
obfuscation, so IDs and obfuscated names are both invalidated by an update.
Birdify depends on neither:

- **Resources** are resolved by name at runtime.
- **Obfuscated members** are found at runtime by `Targets.kt`. Each one is
  identified by something R8 leaves alone: a `toString` label, an enum
  constant's name, or a signature made of unobfuscated types. The sections
  above describe each search. [DexKit](https://github.com/LuckyPray/DexKit) runs
  them over X's dex the first time a new X build starts, which takes under a
  second. The results are cached in X's cache directory against the APK and the
  module, so later launches skip it.

Every search must match exactly once. If X changes enough that one finds
nothing or several candidates, the log says so (`targets found in … ms: 5/6,
missing [...]`) and that hook stays off, while the rest keep working.

`resync.sh` repeats the same searches against an APK with `dexdump`, so a
release that breaks one can be spotted without a device. A field found by
printing cannot be picked without running X, so for those it checks that the
label and at least one field of the right type exist:

```sh
./resync.sh ~/Downloads/com.twitter.android_12.41.0.apkm
```

It also reports each resource Birdify depends on, flags the ones X no longer
has, and suggests replacements. Fixing a breakage should mean adjusting a
search in `Targets.kt`, editing a name in `AppHook.kt` or renaming a file under
`overlay/src/main/res`, never chasing a new ID.

Two rules keep it durable: never hardcode a resource ID, and never name an
obfuscated class or member. CI rejects both. The bird is bundled in
`app/src/main/res/drawable/bird_blue.xml` because X no longer ships a bird
vector to borrow.

### Known gaps

- Some screens hardcode lights out regardless of the theme setting, and stay
  black: the video tab, the Grok chat host and the payments cheque scanner.
- `ic_vector_x_circle` was removed in X 12.29.1, so the circular X badge keeps its
  original look. `ic_vector_x_card` belongs to a dynamic feature module that may
  not be installed.
- The post detail screen still has a Grok button in its top bar, and the side
  menu still has "Get Grok". X draws both unconditionally, with no flag or
  switch to clear. From X 12.52.0 the side menu's Grok bot row (labelled "Try
  Grok bot", "Automate work" and so on) is also drawn unconditionally: its
  switch was removed, and the remaining ones only pick its label and where a
  tap goes.
- Tested against X 12.54.3.

While I'll try and stay on top of updates, please open an issue if I haven't updated yet.

## License

[MIT](LICENSE)
