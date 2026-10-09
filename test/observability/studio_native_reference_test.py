"""Actual upstream NativeWorkflowConverter regression; requires Studio runtime/source."""
import copy
import unittest
from openjiuwen_studio.core.dsl_converter.converter.converter_native import NativeWorkflowConverter


class NativeReferenceTest(unittest.TestCase):
    def check(self, data):
        canvas = {"nodes": [{"id": "start_old", "type": "1", "data": {}}, {"id": "if_old", "type": "4", "data": data}],
                  "edges": [{"sourceNodeID": "start_old", "targetNodeID": "if_old", "sourcePortID": "yes"}]}
        changed, mapping = NativeWorkflowConverter().regenerate_canvas_ids(copy.deepcopy(canvas))
        self.assertEqual(changed["edges"][0]["sourceNodeID"], mapping["start_old"])
        self.assertEqual(changed["edges"][0]["sourcePortID"], "yes")
        return changed["nodes"][1]["data"], mapping

    def test_condition_left_and_right_remapped(self):
        data, mapping = self.check({"branches": [{"branchId": "yes", "conditions": [{"left": {"type": "ref", "content": ["start_old", "amount"]}, "right": {"type": "ref", "content": ["start_old", "limit"]}}]}]})
        condition = data["branches"][0]["conditions"][0]
        self.assertEqual(condition["left"]["content"], [mapping["start_old"], "amount"])
        self.assertEqual(condition["right"]["content"], [mapping["start_old"], "limit"])

    def test_http_url_and_nested_ref_remapped(self):
        data, mapping = self.check({"inputs": {"httpRequestParam": {"url": {"type": "ref", "content": ["start_old", "url"]}}}})
        self.assertEqual(data["inputs"]["httpRequestParam"]["url"]["content"][0], mapping["start_old"])

    def test_constants_literals_unknown_and_malformed_refs_preserved(self):
        original = {"literal": "start_old", "constant": {"type": "constant", "content": ["start_old", "x"]},
                    "constant_nested": {"type": "constant", "content": {"type": "ref", "content": ["start_old", "literal_not_reference"]}},
                    "unknown": {"type": "ref", "content": ["external_old", "x"]}, "bad": {"type": "ref", "content": []},
                    "bad2": {"type": "ref", "content": [{"not": "an id"}]}}
        data, _ = self.check(original)
        self.assertEqual(data, original)

    def test_existing_input_parameter_contract_preserved(self):
        data, mapping = self.check({"inputs": {"inputParameters": {"amount": {"type": "ref", "content": ["start_old", "amount"]}}}})
        self.assertEqual(data["inputs"]["inputParameters"]["amount"]["content"], [mapping["start_old"], "amount"])


if __name__ == "__main__":
    unittest.main()
