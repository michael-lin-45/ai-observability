"""Studio evaluation creation must return the ID needed by follow-up API calls."""
import unittest
from unittest.mock import patch

from openjiuwen_studio.core.manager import evaluation as evaluation_manager
from openjiuwen_studio.schemas.evaluation import EvaluationCreate


class EvaluationCreateResponseTest(unittest.TestCase):
    @patch.object(evaluation_manager.evaluation_repository, "create")
    def test_success_response_includes_created_evaluation_id(self, create):
        create.return_value = {"code": 200, "message": "Dl register successfully."}
        request = EvaluationCreate(suite_name="local_track_a", space_id="local_space")

        response = evaluation_manager.evaluation_create(request, {})

        expected_id = create.call_args.args[0]["evaluation_id"]
        self.assertEqual(response["code"], 200)
        self.assertEqual(response["data"]["evaluation_id"], expected_id)

    @patch.object(evaluation_manager.evaluation_repository, "create")
    def test_failed_create_does_not_fabricate_an_id(self, create):
        create.return_value = {"code": 400, "message": "insert rejected"}

        response = evaluation_manager.evaluation_create(
            EvaluationCreate(suite_name="local_track_a", space_id="local_space"), {}
        )

        self.assertEqual(response, {"code": 400, "message": "insert rejected"})


if __name__ == "__main__":
    unittest.main()
