"""R37 strict row-level oracle contracts. Native source capture is a separate gate."""
import copy
import math
import unittest
from jiuwen_evt10_span_oracle import OracleFailure, oracle, parse_epoch


def row(sid, identity, phase, start, end, parent=None, scope='tracerotel', service='root'):
    return dict(trace_id='trace-1', span_id=sid, identity=identity, phase=phase, attempt=1,
                instrumentation_scope=scope, service=service, parent_span_id=parent,
                start_time=start, end_time=end, status_code='OK')


def rows():
    return [row('server','req','server',1000,9000),
            row('route','route-1','chain',1100,2000,'server'),
            row('summary','summary-1','chain',7000,8000,'server'),
            row('llm','llm-1','llm',1200,1900,'route')]


def spec():
    return dict(schema_version=2,trace_id='trace-1',unit='epoch_ms',
                phases=[('server',1),('chain',2),('llm',1)],
                expected_executions=[{k:r[k] for k in ('identity','attempt','phase','service','instrumentation_scope')}
                                     for r in rows()],external_parent_ids=[])


class TimeTest(unittest.TestCase):
    def test_ns_and_iso_fraction_are_exact(self):
        self.assertEqual(parse_epoch(1700000000000000001,'epoch_ns','start'),1700000000000000001)
        self.assertEqual(parse_epoch('2023-11-14T22:13:20.000000001Z','iso','start'),1700000000000000001)
        self.assertEqual(parse_epoch('2023-11-15T06:13:20.000000001+08:00','iso','start'),1700000000000000001)
        self.assertEqual(parse_epoch('1700000000.000000001','epoch_s','start'),1700000000000000001)
        from decimal import Decimal
        self.assertEqual(parse_epoch(Decimal('1.5'),'epoch_s','start'),1500000000)

    def test_bad_times_fail_controlled(self):
        for value,unit in [(None,'iso'),('', 'iso'),('bad','iso'),('2026-01-01T00:00:00','iso'),
                           (True,'epoch_s'),(0,'epoch_ns'),(-1,'epoch_ms'),('0.1','epoch_ns'),
                           ('1.000000000000000000000000000001','epoch_ns'),(1.5,'epoch_s'),('2023-11-14T22:13:20+00:99','iso'),(math.nan,'epoch_s'),(math.inf,'epoch_s'),('1e999','epoch_ns'),(1,'wrong')]:
            with self.subTest(value=value,unit=unit),self.assertRaises(OracleFailure):parse_epoch(value,unit,'f')


class StrictOracleTest(unittest.TestCase):
    def test_missing_source_rejects_existing_false_green(self):
        # Old implementation ignores the extra schema/manifest and passes these valid rows.
        legacy={'trace_id':'trace-1','unit':'epoch_ms','phases':[('server',1),('chain',2),('llm',1)],
                'owner_field':'service','expected_owners':{'root'}}
        for r in rows():r['owner']='sdk'
        with self.assertRaises(OracleFailure):oracle(legacy,rows())

    def verify(self,platform=None,source=None,plan=None):
        return oracle(spec() if plan is None else plan, rows() if platform is None else platform,
                      copy.deepcopy(rows()) if source is None else source)

    def test_declared_serial_phases_and_source_set_pass_without_input_mutation(self):
        data=rows();before=copy.deepcopy(data)
        result=self.verify(data)
        self.assertEqual(result['spans'],4)
        self.assertEqual(result['source_platform_delta'],{'missing':0,'extra':0,'changed':0})
        self.assertEqual(data,before)

    def test_empty_foreign_missing_or_extra_rows_cannot_pass(self):
        for data in ([],rows()[:-1],rows()+[row('extra','new-exec','adapter.extra',8100,8200,'server')],
                     [dict(rows()[0],trace_id='other'),*rows()[1:]]):
            with self.subTest(size=len(data)),self.assertRaises(OracleFailure):self.verify(data)

    def test_serial_and_overlapping_duplicates_fail_by_execution_even_if_count_is_adjusted(self):
        for start,end in [(2100,2200),(1150,1500)]:
            data=rows()+[row('duplicate','route-1','chain',start,end,'server')]
            plan=spec();plan['phases']=[('server',1),('chain',3),('llm',1)]
            with self.subTest(start=start,manifest='frozen'),self.assertRaisesRegex(OracleFailure,'duplicate execution'):
                self.verify(data,copy.deepcopy(data))
            with self.subTest(start=start,manifest='count-altered'),self.assertRaisesRegex(OracleFailure,'phase counts'):
                self.verify(data,copy.deepcopy(data),plan)

    def test_llm_duplicate_and_second_instrumenter_same_service_fail(self):
        for scope in ('tracerotel','adapter'):
            data=rows()+[row('llm-extra','llm-1','llm',2500,2600,'route',scope=scope)]
            with self.subTest(scope=scope),self.assertRaisesRegex(OracleFailure,'duplicate execution'):
                self.verify(data,copy.deepcopy(data))

    def test_actual_scope_and_service_are_independently_locked(self):
        for field,value in [('instrumentation_scope','adapter'),('service','another-service'),('attempt',2),
                            ('identity','invented'),('status_code','UNKNOWN')]:
            data=rows();data[-1][field]=value
            with self.subTest(field=field),self.assertRaises(OracleFailure):self.verify(data,copy.deepcopy(data))

    def test_source_and_platform_require_same_ids_parent_times_and_status_not_just_totals(self):
        for field,value in [('span_id','replacement'),('start_time',1201),('end_time',1901),
                            ('parent_span_id','server'),('status_code','ERROR')]:
            source=rows();source[-1][field]=value
            with self.subTest(field=field),self.assertRaises(OracleFailure):self.verify(source=source)

    def test_missing_source_is_controlled_with_v2_spec(self):
        with self.assertRaises(OracleFailure):oracle(spec(),rows())

    def test_schema_unknown_keys_and_incomplete_manifest_reject(self):
        for plan in [dict(spec(),owner_field='service'),dict(spec(),expected_owner='sdk'),
                     dict(spec(),schema_version=1),dict(spec(),expected_executions=[]),
                     dict(spec(),phases=[('server',1)])]:
            with self.subTest(keys=list(plan)),self.assertRaises(OracleFailure):self.verify(plan=plan)

    def test_bad_identity_types_missing_fields_and_duplicate_span_ids_fail(self):
        for field,value in [('span_id',None),('identity',''),('attempt',True),('attempt',0),
                            ('service',None),('instrumentation_scope',''),('end_time',100)]:
            data=rows();data[-1][field]=value
            with self.subTest(field=field,value=value),self.assertRaises(OracleFailure):self.verify(data)
        data=rows();data[-1]['span_id']='route'
        with self.assertRaises(OracleFailure):self.verify(data)

    def test_orphan_parent_and_parent_cycle_reject(self):
        data=rows();data[-1]['parent_span_id']='missing'
        with self.assertRaises(OracleFailure):self.verify(data,copy.deepcopy(data))
        data=rows();data[0]['parent_span_id']='llm'
        with self.assertRaises(OracleFailure):self.verify(data,copy.deepcopy(data))

    def test_multiple_services_are_legal_without_merging_instrumenter_identity(self):
        data=rows();data[-1]['service']='leaf'
        plan=spec();plan['expected_executions'][-1]['service']='leaf'
        self.assertEqual(self.verify(data,copy.deepcopy(data),plan)['services'],['leaf','root'])


class EntrypointTest(unittest.TestCase):
    def run_cli(self, plan, platform, source):
        import json, subprocess, sys, tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            for name, value in [('spec',plan),('platform',platform),('source',source)]:
                (root/(name+'.json')).write_text(json.dumps(value),encoding='utf-8')
            output=root/'verdict.json'
            args=[sys.executable,str(Path(__file__).with_name('jiuwen_evt10_span_oracle.py')),
                  '--spec',str(root/'spec.json'),'--platform',str(root/'platform.json'),
                  '--source',str(root/'source.json'),'--output',str(output)]
            process=subprocess.run(args,capture_output=True,text=True)
            self.assertTrue(output.exists(),'CLI did not emit its bounded verdict')
            verdict=__import__('json').loads(output.read_text(encoding='utf-8'))
            return process.returncode,verdict

    def test_real_json_fractional_numbers_preserve_nanosecond_differences(self):
        import json,subprocess,sys,tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory);plan=spec();plan['unit']='epoch_s'
            (root/'spec.json').write_text(json.dumps(plan),encoding='utf-8')
            for name,tail in [('platform','001'),('source','002')]:
                data=rows()
                for r in data:r['start_time']='1700000000.000000'+tail;r['end_time']=1700000001
                raw=json.dumps(data).replace('"1700000000.000000'+tail+'"','1700000000.000000'+tail)
                (root/(name+'.json')).write_text(raw,encoding='utf-8')
            for same_source, expected_exit in [(False,1),(True,0)]:
                if same_source:(root/'source.json').write_bytes((root/'platform.json').read_bytes())
                output=root/('verdict-'+str(same_source)+'.json')
                process=subprocess.run([sys.executable,str(Path(__file__).with_name('jiuwen_evt10_span_oracle.py')),
                    '--spec',str(root/'spec.json'),'--platform',str(root/'platform.json'),
                    '--source',str(root/'source.json'),'--output',str(output)],capture_output=True,text=True)
                self.assertEqual(process.returncode,expected_exit,'raw fractional timestamps must compare exactly')
                self.assertEqual(json.loads(output.read_text(encoding='utf-8'))['verdict'],
                                 'ROW_COMPARISON_PASS' if same_source else 'REJECTED')

    def test_cli_runs_real_oracle_and_rejects_counterexamples(self):
        code,verdict=self.run_cli(spec(),rows(),rows())
        self.assertEqual(code,0)
        self.assertEqual(verdict['scope'],'row_level_comparison_only')
        for source in ([],rows()[:-1],[dict(r,span_id='other') for r in rows()]):
            with self.subTest(source_count=len(source)):
                code,verdict=self.run_cli(spec(),rows(),source)
                self.assertEqual(code,1)
                self.assertEqual(verdict['verdict'],'REJECTED')


if __name__=='__main__':unittest.main()
