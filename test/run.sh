#!/bin/bash
# Tests Star's brain without a phone. Needs kotlinc and curl.
set -e
cd "$(dirname "$0")"; T=$(mktemp -d)
curl -fsSL -o "$T/json.jar" https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar
sed 's#https://api.anthropic.com/v1/messages#http://127.0.0.1:8099/v1/messages#' ../app/src/main/java/com/mikevols/star/Brain.kt > "$T/Brain.kt"
kotlinc -nowarn ../app/src/main/java/com/mikevols/star/Turn.kt ../app/src/main/java/com/mikevols/star/Race.kt TurnTest.kt -include-runtime -d "$T/turn.jar"
java -cp "$T/turn.jar" com.mikevols.star.TurnTestKt
kotlinc -nowarn ../app/src/main/java/com/mikevols/star/BargeIn.kt BargeInTest.kt -include-runtime -d "$T/barge.jar"
java -cp "$T/barge.jar" com.mikevols.star.BargeInTestKt
kotlinc -nowarn ../app/src/main/java/com/mikevols/star/Totals.kt TotalsTest.kt -include-runtime -d "$T/tot.jar"
java -cp "$T/tot.jar" com.mikevols.star.TotalsTestKt
kotlinc -nowarn -cp "$T/json.jar" "$T/Brain.kt" BrainTest.kt Base64.kt -include-runtime -d "$T/t.jar"
java -cp "$T/t.jar:$T/json.jar" com.mikevols.star.BrainTestKt
kotlinc -nowarn -cp "$T/json.jar" ../app/src/main/java/com/mikevols/star/BargeIn.kt ../app/src/main/java/com/mikevols/star/LiveWire.kt ../app/src/main/java/com/mikevols/star/FreeWeb.kt LiveTest.kt -include-runtime -d "$T/live.jar"
java -cp "$T/live.jar:$T/json.jar" com.mikevols.star.LiveTestKt
kotlinc -nowarn -cp "$T/json.jar" fake/*.kt Base64.kt ../app/src/main/java/com/mikevols/star/{BargeIn,LiveWire,LiveVoice,FreeWeb}.kt LiveRunTest.kt -include-runtime -d "$T/liverun.jar"
java -cp "$T/liverun.jar:$T/json.jar" com.mikevols.star.LiveRunTestKt
