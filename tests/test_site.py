import unittest
from unittest.mock import patch

import server


class SiteTools(unittest.TestCase):
    def test_unavailable_does_not_start_an_action(self):
        for tool in (server.step_to, server.pour_water, server.recover_dirt):
            with self.subTest(tool=tool.__name__), patch.object(
                    server, "send", return_value={"ready": False}) as send:
                self.assertFalse(tool(3, 10, -4)["ready"])
                send.assert_called_once_with("inspect", x=3, y=10, z=-4)

    def test_action_uses_same_position_and_world(self):
        for tool, action in ((server.step_to, "step"), (server.pour_water, "water"),
                             (server.recover_dirt, "recover_dirt")):
            with self.subTest(action=action), patch.object(
                    server, "send", side_effect=[{"session": "first"}, {"busy": True}]) as send:
                self.assertTrue(tool(-8, 5, 7)["busy"])
                self.assertEqual(send.call_count, 2)
                send.assert_called_with(action, x=-8, y=5, z=7, session="first")
