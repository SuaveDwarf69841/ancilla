# Adds Leaf's Seedling door to the generated Android manifest (run by the workflow).
m = 'android/app/src/main/AndroidManifest.xml'
s = open(m).read()
if 'permission.SEEDLING' not in s:
    s = s.replace('<application', '    <!-- Only an app signed with Leaf\'s key can open the Seedling door. -->\n    <permission android:name="app.dailylog.tracker.permission.SEEDLING" android:protectionLevel="signature|knownSigner"\n        android:knownCerts="@array/seedling_known_certs" />\n' + '    <application', 1)
    s = s.replace('</application>', '        <provider android:name=".SeedlingProvider" android:authorities="app.dailylog.tracker.seedling"\n            android:exported="true" android:permission="app.dailylog.tracker.permission.SEEDLING" />\n' + '    </application>', 1)
    open(m, 'w').write(s)
print(open(m).read())
