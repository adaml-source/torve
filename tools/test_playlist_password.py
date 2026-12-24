"""After editing the provider password in the Add form with the inert marker, check the actual IME.
Requires a disposable TV emulator. Does not type, submit or dump text/identifiers.
"""
import re
import subprocess
import sys
import unittest

class PasswordHandoff(unittest.TestCase):
    def test_password_class(self):
        target = sys.argv[1]
        self.assertRegex(target, r"^emulator-[0-9]+$")
        def shell(*args):
            return subprocess.check_output(["adb","-s",target,"shell",*args],timeout=12).decode(errors="replace")
        front = shell("dumpsys", "activity", "activities")
        self.assertTrue(any("ResumedActivity" in row and "com.torve.app" in row
                            for row in front.splitlines()), "Torve must be foreground")
        state = shell("dumpsys", "input_method")
        # Android stores older EditorInfo entries too. Use the current input client only.
        active = re.split(r"mInputEditorInfo:|mCurAttribute=", state, maxsplit=1)
        self.assertEqual(len(active),2,"Android build must report its current editor")
        editor = active[1].split("mCurToken",1)[0].split("mCurId=",1)[0][:800]
        self.assertTrue("packageName=com.torve.app" in editor, "wrong input client")
        flags = re.search(r"inputType=0x([0-9a-fA-F]+)", editor)
        self.assertIsNotNone(flags,"missing input flags")
        self.assertNotEqual(int(flags[1],16),0,"Not editing. Open the provider password editor first.")
        self.assertEqual(int(flags[1],16) & 0xFFF, 0x81, "editor must use TYPE_TEXT_VARIATION_PASSWORD")

if __name__=="__main__":
    unittest.main(argv=[sys.argv[0]])
