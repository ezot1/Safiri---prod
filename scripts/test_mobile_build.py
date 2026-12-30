import unittest
from check_mobile_build import android, ios, PACKAGE


class SignedClientTests(unittest.TestCase):
    def test_android(self):
        client = {"client_info":{"android_client_info":{"package_name":PACKAGE},"mobilesdk_app_id":"mobile"},
                  "oauth_client":[{"client_type":1,"android_info":{"package_name":PACKAGE,"certificate_hash":"aa"*20}},
                                  {"client_type":3,"client_id":"web"}]}
        config = {"project_info":{"project_id":"demo"},"client":[client]}
        cert = "Signer #1 certificate SHA-1 digest: "+"aa"*20+"\nSigner #1 certificate SHA-256 digest: "+"bb"*32
        res = 'resource 0x12 string/google_app_id\n () "mobile"\nresource 0x13 string/default_web_client_id\n () "web"'
        android(config, PACKAGE, cert, res, "demo", "bb"*32)
        for signer, compiled in [(cert, res.replace("mobile","other")), (cert.replace("bb","cc"),res),
                                 (cert+" Android Debug",res), (cert,res.replace('"web"','"wrong"'))]:
            with self.assertRaises(ValueError):
                android(config, PACKAGE, signer, compiled, "demo", "bb"*32)

    def test_ios(self):
        scheme = "app-1-123-ios-abc"
        info = {"CFBundleIdentifier":PACKAGE,"CFBundleURLTypes":[{"CFBundleURLSchemes":[scheme]}]}
        config = {"BUNDLE_ID":PACKAGE,"PROJECT_ID":"demo","GOOGLE_APP_ID":"1:123:ios:abc"}
        ent = {"application-identifier":"TEAM."+PACKAGE,"com.apple.developer.team-identifier":"TEAM",
               "aps-environment":"production"}
        ios(info, config, ent, "demo", "TEAM", scheme)
        for patch in [{"aps-environment":"development"},{"get-task-allow":True},{"application-identifier":"OTHER."+PACKAGE}]:
            with self.assertRaises(ValueError):
                ios(info, config, ent|patch, "demo", "TEAM", scheme)
        with self.assertRaises(ValueError):
            ios(info, config, ent, "demo", "TEAM", "replace-with-encoded-firebase-app-id")
