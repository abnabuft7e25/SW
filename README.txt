BLACK HOLE REMOTE v2
Minecraft 26.3 + Fabric. Source code plus a GitHub build setup.

WHAT IT DOES
Right-click the Black Hole Remote. A black hole opens in the sky above
where you're looking. The 50 nearest chunks turn black, the ground pulls
up into the hole, and the terrain is erased from the middle outward.
About 8 seconds in total. The remote recharges for 1 minute.
Overworld only.

GET THE JAR (no installs needed; GitHub builds it for free)
1. Make a free account at github.com, then click "New repository".
2. Upload the contents of this folder (settings.gradle.kts, build.gradle.kts,
   gradle.properties, README.txt, src/, and .github/) and commit.
3. Make sure .github/workflows/build.yml is in the repo. If the upload
   skipped it, click "Add file" > "Create new file", type
   .github/workflows/build.yml as the name, and paste in the contents of
   build.yml from this folder.
4. Open the Actions tab. When "Build mod jar" turns green, click that run,
   scroll to "Artifacts", and download blackhole-jar.
5. Unzip it. The mod is blackhole-2.0.0.jar.

BUILD LOCALLY (optional; needs Java 25 and Gradle 9.6.0)
   gradle build
   Output: build/libs/blackhole-2.0.0.jar

INSTALL
Put the jar and Fabric API 0.166.2+26.3 in the mods folder of a Fabric
profile for Minecraft 26.3 (Fabric Loader 0.19.5 or newer).

GET THE ITEM
   /give @p blackhole:black_hole_remote
Or craft it: echo shards in a cross around a nether star.

TUNING
Edit the numbers at the top of BlackHoleManager.java:
   DIG_PER_TICK     faster erase, more lag
   DIG_DEPTH        how deep the ground is removed
   COOLDOWN_TICKS   time between uses

WARNING: this permanently erases terrain. Test in a throwaway world first.
