import json
import os
import tempfile
import unittest

import scrub_xml


class ScrubXmlTests(unittest.TestCase):
    def test_discards_private_attributes_and_password_subtrees(self):
        source = """<hierarchy>
          <node package="com.whatsapp" class="android.widget.FrameLayout"
                bounds="[0,0][1080,2400]" text="ROOT SECRET"
                content-desc="PRIVATE DESCRIPTION" hint="PRIVATE HINT">
            <node package="com.whatsapp" class="android.widget.TextView"
                  resource-id="A private contact name" bounds="[0,0][10,10]"
                  text="اسم شخصي" content-desc="PRIVATE LABEL" />
            <node package="com.whatsapp" class="android.widget.EditText"
                  resource-id="com.whatsapp:id/password" password="true"
                  bounds="[0,0][100,40]" text="PASSWORD SECRET">
              <node package="com.whatsapp" class="android.widget.TextView"
                    text="NESTED SECRET" bounds="[0,0][10,10]" />
            </node>
            <node package="com.whatsapp" class="android.widget.ImageView"
                  resource-id="com.whatsapp:id/contact_photo"
                  bounds="[10,20][70,80]" />
            <node package="com.whatsapp" class="android.widget.ImageView"
                  resource-id="com.whatsapp:id/contact_photo"
                  bounds="[10,100][70,160]" />
            <node package="com.whatsapp" class="android.widget.ImageView"
                  resource-id="com.whatsapp:id/contact_photo"
                  bounds="[10,180][70,240]" />
          </node>
        </hierarchy>"""
        with tempfile.TemporaryDirectory() as directory:
            input_path = os.path.join(directory, "raw.xml")
            output_path = os.path.join(directory, "safe.json")
            with open(input_path, "w", encoding="utf-8") as handle:
                handle.write(source)
            scrub_xml.main(input_path, output_path)
            with open(output_path, "rb") as output_file:
                raw = output_file.read()
            decoded = raw.decode("ascii")
            document = json.loads(decoded)

        for secret in ("SECRET", "PRIVATE", "اسم شخصي", "contact name"):
            self.assertNotIn(secret, decoded)
        self.assertEqual(2, document["schemaVersion"])
        children = document["root"]["children"]
        self.assertEqual("<redacted-id>", children[0]["viewId"])
        self.assertEqual("<password-field>", children[1]["className"])
        self.assertEqual("", children[1]["pkg"])
        self.assertIsNone(children[1]["viewId"])
        self.assertEqual([], children[1]["children"])
        self.assertEqual(2, len(children[2:]))
        self.assertEqual(3, children[-1]["repeat"])
        self.assertNotIn("text", document["root"])
        self.assertNotIn("content-desc", decoded)


if __name__ == "__main__":
    unittest.main()
