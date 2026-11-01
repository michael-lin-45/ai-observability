import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import hashlib
import io
import zipfile
from unittest.mock import patch, MagicMock
import jiuwen_dynamic_meter as driver
from jiuwen_dynamic_meter import PHASES, verify_receipt

def receipt(active=True):
    return dict(version='bank-dynamic-meter-result/v1', pid=123, nonce='owned', business=True, native=active,
                sourceClosed=True, originalCalls=5,
                phases=[dict(phase=phase,counts={'bank_calculator':n} if active else {},pointCount=1 if active else 0)
                        for phase,n in zip(PHASES,[1,2,2,2,3])],origins={name:dict(artifact='owned.jar',artifactSha256='a'*64,classSha256='b'*64) for name in driver.ORIGINS})

class DynamicReceiptTest(unittest.TestCase):
    def verify(self,result,active=True):
        verify_receipt(result,pid=123,nonce='owned',business=True,native=active)
    def test_complete_on_and_off(self):
        self.verify(receipt());self.verify(receipt(False),False)
    def test_empty_and_missing_phase_rejected(self):
        for phases in [[],receipt()['phases'][:-1]]:
            data=receipt();data['phases']=phases
            with self.assertRaises(ValueError):self.verify(data)
    def test_reordered_phase_rejected(self):
        data=receipt();data['phases'][0],data['phases'][1]=data['phases'][1],data['phases'][0]
        with self.assertRaises(ValueError):self.verify(data)
    def test_wrong_identity_and_closed_source_rejected(self):
        for key,value in [('nonce','foreign'),('pid',124),('sourceClosed',False),('originalCalls',4),('version','old')]:
            data=receipt();data[key]=value
            with self.subTest(key=key),self.assertRaises(ValueError):self.verify(data)
    def test_virtual_or_double_counts_rejected(self):
        for counts in [{'intent_match':2},{'bank_calculator':4},{'bank_calculator':1,'a2a_delegate':1}]:
            data=receipt();data['phases'][2]['counts']=counts
            with self.assertRaises(ValueError):self.verify(data)
    def test_double_owner_points_rejected(self):
        data=receipt();data['phases'][0]['pointCount']=2
        with self.assertRaises(ValueError):self.verify(data)
    def test_missing_origins_rejected(self):
        data=receipt();data['origins'].pop(next(iter(data['origins'])))
        with self.assertRaises(ValueError):self.verify(data)
    def test_boolean_shape_not_integer(self):
        data=receipt();data['native']=1
        with self.assertRaises(ValueError):self.verify(data)
    def test_counter_boolean_or_float_rejected(self):
        for value in [True,1.0]:
            data=receipt();data['phases'][0]['counts']['bank_calculator']=value
            with self.subTest(value=value),self.assertRaises(ValueError):self.verify(data)
    def test_point_count_float_rejected(self):
        data=receipt();data['phases'][0]['pointCount']=1.0
        with self.assertRaises(ValueError):self.verify(data)
    def test_arbitrary_origin_names_rejected(self):
        data=receipt();data['origins']={'foreign-'+str(i):{} for i in range(9)}
        with self.assertRaises(ValueError):self.verify(data)
    def test_missing_provenance_still_writes_failure_summary(self):
        with tempfile.TemporaryDirectory() as temp:
            path=Path(temp);out=path/'result'
            command=[sys.executable,str(Path(driver.__file__).resolve()),'--manifest',str(path/'missing.json'),
                     '--manifest-sha256','0'*64,'--provenance',str(path/'missing-provenance.json'),'--output',str(out)]
            result=subprocess.run(command,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True,encoding='utf-8')
            self.assertNotEqual(result.returncode,0)
            self.assertTrue((out/'summary.json').is_file())
            record=json.loads((out/'summary.json').read_text(encoding='utf-8'))
            self.assertFalse(record['complete']);self.assertEqual(record['actualExit'],1)
    def test_cleanup_failure_keeps_process_record(self):
        with tempfile.TemporaryDirectory() as temp:
            class Child:
                pid=123
                def wait(self,timeout):raise subprocess.TimeoutExpired('owned',timeout)
                def poll(self):return None
                def kill(self):raise OSError('owned kill control')
            records=[]
            with patch.object(driver.subprocess,'Popen',return_value=Child()):
                with self.assertRaises(Exception):driver.run_owned(['owned'],Path(temp),'child',{},records,1)
            self.assertEqual(len(records),1)
            self.assertEqual(records[0]['pid'],123)
            self.assertIsNone(records[0]['actualExit'])
    def test_child_workspace_is_the_owned_directory(self):
        with tempfile.TemporaryDirectory() as temp:
            path=Path(temp);child=MagicMock(pid=123,returncode=0);child.wait.return_value=0;child.poll.return_value=0
            with patch.object(driver.subprocess,'Popen',return_value=child) as launch:
                driver.run_owned(['owned'],path,'child',{},[],1)
                self.assertEqual(launch.call_args.kwargs.get('cwd'),path)
    def test_class_hash_bound_to_actual_jar_entry(self):
        with tempfile.TemporaryDirectory() as temp:
            jar=Path(temp)/'owned.jar';data=receipt();contents={name:('owned-class:'+name).encode() for name in driver.ORIGINS}
            with zipfile.ZipFile(jar,'x') as archive:
                for name,value in contents.items():archive.writestr(name.replace('.','/')+'.class',value)
            artifact_sha=driver.sha(jar);artifacts={str(jar):artifact_sha}
            for name,row in data['origins'].items():row.update(artifact=str(jar),artifactSha256=artifact_sha,classSha256=hashlib.sha256(contents[name]).hexdigest())
            driver.verify_origins(data['origins'],artifacts)
            next(iter(data['origins'].values()))['classSha256']='0'*64
            with self.assertRaisesRegex(ValueError,'M7_ORIGIN_CLASS_SHA'):driver.verify_origins(data['origins'],artifacts)
    def test_post_run_unreadable_input_keeps_primary_and_processes(self):
        with tempfile.TemporaryDirectory() as temp:
            path=Path(temp);bank=path/'bank';repo=path/'repo';bank.mkdir();repo.mkdir();out=path/'out'
            provenance=path/'provenance.json';provenance.write_text(json.dumps(dict(source={},classes={},dependencies={})),encoding='utf-8')
            cp=[]
            for i in range(178):
                jar=path/(str(i)+'.jar');jar.write_bytes(b'owned');cp.append(dict(path=str(jar),sha256=driver.sha(jar)))
            manifest=path/'manifest.json';manifest.write_text(json.dumps(dict(version='bank-dynamic-meter-input/v1',classpath=cp)),encoding='utf-8')
            argv=['owned','--manifest',str(manifest),'--manifest-sha256',driver.sha(manifest),'--provenance',str(provenance),'--output',str(out)]
            real_sha=driver.sha;failed=[False]
            def read(p):
                if failed[0] and Path(p).name=='BankDynamicMeterCarrier.java':raise PermissionError('owned read failure')
                return real_sha(p)
            def compile_failure(command,directory,name,env,records,timeout):
                row=dict(name=name,pid=123,actualExit=1,natural=True);records.append(row);failed[0]=True;return row
            with patch.object(sys,'argv',argv),patch.object(driver,'BANK',bank),patch.object(driver,'REPOSITORY',repo),patch.object(driver,'sha',side_effect=read),patch.object(driver,'run_owned',side_effect=compile_failure),patch.object(sys,'stdout',io.StringIO()):
                self.assertEqual(driver.main(),1)
            summary=json.loads((out/'summary.json').read_text(encoding='utf-8'))
            self.assertEqual(summary['primaryError']['code'],'M7_COMPILE_FAILED');self.assertEqual(len(summary['processes']),1)
            self.assertTrue(summary['manifestStable']);self.assertTrue(summary['artifactsStable'])
            self.assertTrue(any(e['field']=='fixtureAfter' and e['kind']=='PermissionError' for e in summary['guardFailures']))
    @unittest.skipUnless((driver.JAVA/'java.exe').is_file(),'owned JDK17 unavailable')
    def test_actual_owned_timeout_reaps_java(self):
        with tempfile.TemporaryDirectory() as temp:
            path=Path(temp);source=path/'OwnedM7Block.java';source.write_text('class OwnedM7Block { public static void main(String[] a) throws Exception { Thread.sleep(60000); } }',encoding='utf-8');records=[]
            environment=driver.build_environment(driver.os.environ,driver.JAVA/'java.exe',path)
            with self.assertRaises(subprocess.TimeoutExpired):driver.run_owned([str(driver.JAVA/'java.exe'),str(source)],path,'owned-timeout',environment,records,.2)
            self.assertEqual(len(records),1);self.assertIs(type(records[0]['actualExit']),int);self.assertFalse(records[0]['natural']);self.assertTrue(records[0]['timedOut'])
            print('M7_TIMEOUT_CONTROL '+json.dumps(records[0],sort_keys=True))

if __name__ == '__main__':
    unittest.main()
