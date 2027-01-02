b='android/app/src/main/java/app/mnemora/'
def sub(f,a,n):
    s=open(b+f).read(); assert a in s,a; open(b+f,'w').write(s.replace(a,n,1))
p=b+'capture/AutoFindController.kt'
s=open(p).read()
for kind in ('Communities','Updates'):
    a=f'''            session.waChecked{kind}Tab = true
            if (tryClickWhatsApp{kind}Tab(root)) {{
'''
    n=f'''            if (tryClickWhatsApp{kind}Tab(root)) {{
                session.waChecked{kind}Tab = true
'''
    assert a in s; s=s.replace(a,n,1)
    i=s.index(n); end='                return true\n            }\n'; j=s.index(end,i)+len(end)
    s=s[:j]+f'''            // Cold start: wait for the tab bar. If still hidden, leave the restored sub-screen.
            if (session.waAttempts == 5) return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            if (session.waAttempts < 10) return false
            session.waChecked{kind}Tab = true
'''+s[j:]
a='''            if (runCatching { tabNode.isSelected }.getOrDefault(false)) {
                false'''
h=s.index('private fun tryClickWhatsAppUpdatesTab')
assert s[h:].count(a)>=2
s=s[:h]+s[h:].replace(a,a[:-5]+'true',2)
open(p,'w').write(s)
a='''            if (text.isEmpty() && desc.isEmpty()) return@findFirstMatchingNode false
            if (id.contains("search_src_text")'''
sub('capture/AutoFindController.kt',a,'''            if (text.isEmpty() && desc.isEmpty()) return@findFirstMatchingNode false
            if (desc.contains("profile photo", true) || desc.contains("profile picture", true)) return@findFirstMatchingNode false
            if (id.contains("search_src_text")''')
sub('domain/AutoFindMatcher.kt','(targetValue * 0.02).toLong().coerceIn(2L, 50L)','(targetValue * 0.10).toLong().coerceAtLeast(5L)')
sub('data/AppSwitchStore.kt','biometricLockEnabled = activeDao.getMeta(META_BIOMETRIC_LOCK) == "1"','''// Never chosen yet: lock by default when the phone has a screen lock.
                biometricLockEnabled = activeDao.getMeta(META_BIOMETRIC_LOCK)?.let { it == "1" }
                    ?: (appContext.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true)''')
