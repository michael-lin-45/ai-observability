import json,yaml
from pathlib import Path
from openapi_spec_validator import validate
from jsonschema import Draft202012Validator, FormatChecker
base=Path('observability/docs/contracts')
doc=yaml.safe_load((base/'openapi-v1.yaml').read_text(encoding='utf8'))
validate(doc)
schema=json.loads((base/'events-schema-v1.json').read_text(encoding='utf8'))
Draft202012Validator.check_schema(schema)
val=Draft202012Validator(schema,format_checker=FormatChecker())
for key,s in schema['$defs'].items():
    assert doc['components']['schemas'][key]==s
    for ex in s['examples']:
        val.validate(ex)
        if key=='BusinessEvent':
            val.validate({**ex,'event_type':ex['event_type'].replace('app_', 'mbank_')})
        assert not val.is_valid({**ex,'event_type':'app_unsupported'})
        assert not val.is_valid({k:v for k,v in ex.items() if k!='producer'})
print('validated',len(doc['paths']),'paths and both dialects of all examples')
