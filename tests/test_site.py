import unittest
from unittest.mock import patch

import server


class SiteTools(unittest.TestCase):
    def test_drop_scan_limits_and_item(self):
        with patch.object(server, "send", return_value={"total": 7}) as send:
            for radius in (0, 33, -1):
                with self.assertRaises(ValueError):
                    server.dropped_items("sugar_cane", radius)
            send.assert_not_called()
            self.assertEqual(server.dropped_items("sugar_cane", 24)["total"], 7)
            send.assert_called_once_with("drops", block="minecraft:sugar_cane", blocks=24)

    def test_remove_checks_expected_and_session(self):
        with patch.object(server, "send", return_value={"session":"first","block":"minecraft:stone"}) as send:
            self.assertIn("error",server.remove_block(1, 2, 3, "dirt"))
            self.assertEqual(send.call_count, 1)
        with patch.object(server, "send", side_effect=[{"session":"first","block":"minecraft:stone"},{"busy":True}]) as send:
            self.assertTrue(server.remove_block(1, 2, 3, "stone")["busy"])
            send.assert_called_with("remove", x=1, y=2, z=3, block="minecraft:stone", session="first")

    def test_inventory_boundaries(self):
        for src, dest in ((8,1),(9,9),(36,0),(11,-1)):
            with self.assertRaises(ValueError):
                server.equip_stack(src,dest,"hopper")
        with patch.object(server, "send", side_effect=[{"session":"world"}, {"status":"swap requested"}]) as send:
            server.equip_stack(9,0,"hopper")
            send.assert_called_with("equip", x=9, y=0, block="minecraft:hopper", session="world")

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
