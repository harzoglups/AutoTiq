# Project-specific R8 rules.
#
# AndroidX (Compose, Room, WorkManager, Lifecycle), Hilt/Dagger, Retrofit and Play Services ship
# their own consumer rules, so no broad -keep is needed here. Broad keeps block R8 and Play Console
# flags the app for low DEX optimization. Add a narrow rule only for code reached by reflection.

# Readable stack traces in Play Console crash reports (mapping.txt is bundled in the AAB)
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# osmdroid references optional classes that are not on the classpath
-dontwarn org.osmdroid.**
