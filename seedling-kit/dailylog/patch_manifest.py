# Adds Leaf's Seedling door to the generated Android manifest (run by add.sh).
m = 'android/app/src/main/AndroidManifest.xml'
s = open(m).read()
if 'com.seedling.leaf' not in s:  # since Android 11 an app can't tell that another is installed unless it names it
    see = '<package android:name="com.seedling.leaf" />'
    s = s.replace('<queries>', '<queries>' + see, 1) if '<queries>' in s else s.replace('<application', '<queries>' + see + '</queries>\n    <application', 1)
    open(m, 'w').write(s)
if 'permission.SEEDLING' not in s:
    s = s.replace('<application', '    <!-- Only an app signed with Leaf\'s key can open the Seedling door. -->\n    <permission android:name="app.dailylog.tracker.permission.SEEDLING" android:protectionLevel="signature|knownSigner"\n        android:knownCerts="@array/seedling_known_certs" />\n' + '    <application', 1)
    s = s.replace('</application>', '        <provider android:name=".SeedlingProvider" android:authorities="app.dailylog.tracker.seedling"\n            android:exported="true" android:permission="app.dailylog.tracker.permission.SEEDLING" />\n' + '    </application>', 1)
    open(m, 'w').write(s)
