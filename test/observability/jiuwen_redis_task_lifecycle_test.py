"""R37-C02 oracle rejection vectors; direct/discovery must run the same set."""
import copy
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest import mock
import jiuwen_redis_task_lifecycle as subject
from jiuwen_redis_task_lifecycle import check_ttl, check_decay, check_views, check_snapshot, canonical
from jiuwen_shadow_first_create import Rejected


def lifecycle_fixture():
    spec={'run':'owned','context':'银行/+','ttlSeconds':300}
    keys={'task':'t','index':'i','ready':'r'}
    candidates={}
    for writer in ('A','B'):
        candidates[writer]=json.dumps({'task':{'id':'c02-task-owned','contextId':'银行/+',
            'status':{'state':'TASK_STATE_WORKING','timestamp':'2026-10-30T00:00:00Z'},
            'metadata':{'batchId':'batch-'+writer+'-owned','writer':writer,
            'payload':{'label':'原文-'+writer,'tags':[writer,'原生'],'enabled':True},
            'inputBoundary':{'turn':'turn-'+writer+'-owned','session':'银行/+'}}}})
    raw=candidates['A']
    def snapshot(now,ttl,deleted=False):
        return {'raw':{'task':None if deleted else raw,'index':None if deleted else '1','ready':'1'},
                'keys':['r'] if deleted else ['i','r','t'],
                'pttl':{'task':-2 if deleted else ttl,'index':-2 if deleted else ttl,'ready':ttl},
                'serverStartMs':now,'serverEndMs':now,'elapsedMs':300000-ttl}
    def views(value):return {'getA':value,'getB':value,'ownerA':[] if value is None else [value],
                              'ownerB':[] if value is None else [value],'foreign':[]}
    writer={'wonA':True,'wonB':False,'arrived':2,'initialOwner':[],'readyBeforeCreate':'1',
            'beforeViews':snapshot(1000000,300000),'afterViews':snapshot(1000100,299900),'views':views(raw)}
    replacement=json.loads(raw);replacement['task']['status']={'state':'TASK_STATE_COMPLETED','timestamp':'2026-10-30T00:00:01Z'}
    replacement['task']['metadata']['readerCAS']='committed';replacement=json.dumps(replacement)
    reader={'beforeViews':snapshot(1002100,297900),'afterViews':snapshot(1002200,297800),'views':views(raw),
            'recreate':False,'rawAfterRecreate':raw,'cas':True,'staleCas':False,'staleDelete':False,'delete':True,
            'replacementRaw':replacement,**dict.fromkeys(['rawAfterCas','rawAfterStaleCas','rawAfterStaleDelete'],replacement),
            'afterDelete':snapshot(1002300,297700,True),'deletedViews':views(None)}
    deleted={'beforeViews':snapshot(1004300,295700,True),'afterViews':snapshot(1004400,295600,True),'views':views(None)}
    return spec,keys,candidates,writer,reader,deleted


class LifecycleOracleTest(unittest.TestCase):
    def test_positive_ttl_is_not_sufficient(self):
        # Historical predicate TTL>0 false-greens overlong and mismatched expiration.
        values = {'task': 600000, 'index': 600000, 'ready': 600000}
        self.assertTrue(all(v > 0 for v in values.values()))
        with self.assertRaises(Rejected): check_ttl({'pttl': values, 'elapsedMs': 10}, 300000)

    def test_ttl_lower_upper_and_skew(self):
        good = {'pttl': {'task': 299900, 'index': 299910, 'ready': 299800}, 'elapsedMs': 300}
        check_ttl(good, 300000)
        for key, value in [('task', -1), ('index', -2), ('ready', 0), ('task', True),
                           ('index', 300001), ('task', 290000), ('index', 298800)]:
            bad = copy.deepcopy(good); bad['pttl'][key] = value
            with self.subTest(key=key, value=value), self.assertRaises(Rejected): check_ttl(bad, 300000)

    def test_decay_rejects_renewal_and_persistence(self):
        first = {'pttl': dict.fromkeys(['task','index','ready'], 290000),
                 'serverStartMs': 1000000, 'serverEndMs': 1000010}
        later = {'pttl': dict.fromkeys(['task','index','ready'], 280000),
                 'serverStartMs': 1010000, 'serverEndMs': 1010010}
        check_decay(first, later)
        for value in [300000, -1, 200000]:
            bad = copy.deepcopy(later); bad['pttl']['index'] = value
            with self.subTest(value=value), self.assertRaises(Rejected): check_decay(first, bad)

    def test_restart_individual_tolerance_cannot_hide_dual_key_skew(self):
        first={'pttl':dict.fromkeys(['task','index','ready'],300000),
               'serverStartMs':1000000,'serverEndMs':1000000}
        later={'pttl':{'task':299000,'index':297500,'ready':298000},
               'serverStartMs':1002000,'serverEndMs':1002000}
        with self.assertRaises(Rejected): check_decay(first,later)

    def test_full_views_and_no_boolean_numeric_equivalence(self):
        raw = '{"task":{"metadata":{"enabled":true,"nested":["原文","A"]}}}'
        good = {'getA':raw,'getB':raw,'ownerA':[raw],'ownerB':[raw],'foreign':[]}
        check_views(good,raw)
        for field in good:
            bad=copy.deepcopy(good);bad[field]=[raw] if field=='foreign' else None
            with self.subTest(field=field), self.assertRaises(Rejected): check_views(bad,raw)
        bad=copy.deepcopy(good);bad['getB']=raw.replace('true','1')
        with self.assertRaises(Rejected): check_views(bad,raw)
        with self.assertRaises(Rejected): canonical('{"a":1,"a":2}')

    def test_no_list_repair_or_extra_keys_allowed(self):
        keys={'task':'t','index':'i','ready':'r'}
        good={'raw':{'task':'RAW','index':'1','ready':'1'},'keys':['i','r','t']}
        check_snapshot(good,keys,'RAW')
        for field in ['index','ready','task']:
            bad=copy.deepcopy(good);bad['raw'][field]=None
            with self.subTest(field=field),self.assertRaises(Rejected): check_snapshot(bad,keys,'RAW')
        bad=copy.deepcopy(good);bad['keys'].append('alien')
        with self.assertRaises(Rejected): check_snapshot(bad,keys,'RAW')

    def test_deleted_views_are_really_empty(self):
        check_views({'getA':None,'getB':None,'ownerA':[],'ownerB':[],'foreign':[]},None)
        with self.assertRaises(Rejected): check_views({'getA':None,'getB':None,'ownerA':['stale'],'ownerB':[],'foreign':[]},None)

    def test_three_complete_phases_and_writer_rejections(self):
        spec,keys,candidates,writer,reader,deleted=lifecycle_fixture()
        winner,raw=subject.writer_oracle(writer,spec,keys,candidates)
        self.assertEqual('A',winner);subject.reader_oracle(reader,writer,keys,raw);subject.deleted_oracle(deleted,reader,keys)
        mutations=[lambda r:r.update(wonA=True,wonB=True),lambda r:r.update(wonA=False,wonB=False),
                   lambda r:r.update(wonB=0),lambda r:r.update(readyBeforeCreate=None),
                   lambda r:r.update(initialOwner=['stale']),lambda r:r.update(arrived=1),
                   lambda r:r['beforeViews']['raw'].update(task=candidates['B']),
                   lambda r:r['beforeViews']['raw'].update(index=None),
                   lambda r:r['views'].update(ownerA=[raw,raw]),lambda r:r['views'].update(foreign=[raw])]
        for index,mutate in enumerate(mutations):
            bad=copy.deepcopy(writer);mutate(bad)
            with self.subTest(vector=index),self.assertRaises(Rejected):subject.writer_oracle(bad,spec,keys,candidates)

    def test_candidate_payload_context_and_timestamp_rejections(self):
        spec,keys,candidates,writer,_,_=lifecycle_fixture()
        for field in ['id','contextId','status','metadata']:
            bad=copy.deepcopy(candidates);value=json.loads(bad['B']);value['task'][field]={} if field in ('status','metadata') else 'wrong';bad['B']=json.dumps(value)
            with self.subTest(field=field),self.assertRaises(Rejected):subject.writer_oracle(writer,spec,keys,bad)
        bad=copy.deepcopy(candidates);bad['A']=bad['A'].replace('2026-10-30T00:00:00Z','2026-10-30T00:00:02Z')
        with self.assertRaises(Rejected):subject.writer_oracle(writer,spec,keys,bad)

    def test_reader_flags_stale_writes_residual_index_and_ttl_rejections(self):
        _,keys,candidates,writer,reader,_=lifecycle_fixture();raw=candidates['A']
        mutations=[lambda r:r.update(recreate=True),lambda r:r.update(cas=False),lambda r:r.update(staleCas=True),
                   lambda r:r.update(staleDelete=True),lambda r:r.update(delete=False),
                   lambda r:r.update(rawAfterRecreate=candidates['B']),lambda r:r.update(rawAfterStaleCas=raw),
                   lambda r:r.update(rawAfterStaleDelete=raw),lambda r:r.update(replacementRaw=raw),
                   lambda r:r['afterDelete']['raw'].update(index='1'),lambda r:r['afterDelete']['pttl'].update(index=1000),
                   lambda r:r['beforeViews']['raw'].update(ready=None),
                   lambda r:r['beforeViews']['pttl'].update(task=300000,index=300000),
                   lambda r:r['afterViews']['pttl'].update(task=298800,index=297300)]
        for index,mutate in enumerate(mutations):
            bad=copy.deepcopy(reader);mutate(bad)
            with self.subTest(vector=index),self.assertRaises(Rejected):subject.reader_oracle(bad,writer,keys,raw)

    def test_deleted_post_list_ready_renewal_or_task_resurrection_rejected(self):
        _,keys,_,_,reader,deleted=lifecycle_fixture()
        for mutate in [lambda r:r['afterViews']['pttl'].update(ready=300000),
                       lambda r:r['afterViews']['raw'].update(index='1'),
                       lambda r:r['beforeViews']['pttl'].update(task=1),
                       lambda r:r['views'].update(ownerA=['resurrected'])]:
            bad=copy.deepcopy(deleted);mutate(bad)
            with self.assertRaises(Rejected):subject.deleted_oracle(bad,reader,keys)

    def test_phase_identity_exit_pid_source_are_bound(self):
        app=Path('owned-app.jar').resolve();spec={'run':'owned'}
        report={'schemaVersion':1,'pid':101,'run':'owned','phase':'writer','storeSource':str(app),'independentPools':True}
        actual={'actual_exit':0,'pid':101,'exitConfirmed':True,'timedOut':False,'primaryError':None,'cleanupErrors':[]}
        subject.phase_oracle(report,spec,actual,app,'writer')
        for field,value in [('pid',102),('pid',True),('run','foreign'),('phase','reader'),('storeSource','wrong.jar'),('independentPools',False),('schemaVersion',True)]:
            bad={**report,field:value}
            with self.subTest(field=field),self.assertRaises(Rejected):subject.phase_oracle(bad,spec,actual,app,'writer')
        for field,value in [('actual_exit',1),('actual_exit',False),('exitConfirmed',False),('timedOut',True),('cleanupErrors',['OSError']),('primaryError','KeyboardInterrupt')]:
            bad={**actual,field:value}
            with self.subTest(field=field),self.assertRaises(Rejected):subject.phase_oracle(report,spec,bad,app,'writer')


class LifecycleProcessSafetyTest(unittest.TestCase):
    def test_wrong_pid_or_configuration_is_rejected_before_admin_actions(self):
        with tempfile.TemporaryDirectory() as name:
            server=subject.OwnedRdbRedis.__new__(subject.OwnedRdbRedis)
            server.directory=Path(name);server.port=1;server.process=mock.Mock(pid=123)
            server.process.poll.return_value=None
            with mock.patch.object(subject,'redis',return_value=b'process_id:999\r\n') as redis:
                with self.assertRaises(Rejected):server.verify()
                self.assertEqual([(1,'INFO','server')], [call.args for call in redis.call_args_list])
            def reply(port,*parts):
                if parts==('INFO','server'):return b'process_id:123\r\n'
                if parts==('PING',):return 'PONG'
                return [b'dir',b'wrong-directory']
            with mock.patch.object(subject,'redis',side_effect=reply):
                with self.assertRaises(Rejected):server.verify()

    def test_save_ack_and_rdb_digest_are_required(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);data=root/'data';data.mkdir()
            server=subject.OwnedRdbRedis.__new__(subject.OwnedRdbRedis);server.directory=data;server.port=1
            with mock.patch.object(server,'verify'),mock.patch.object(subject,'redis',return_value='WRONG'):
                with self.assertRaises(Rejected):server.save(1)
            with mock.patch.object(server,'verify'),mock.patch.object(subject,'redis',return_value='OK'):
                with self.assertRaises(Rejected):server.save(1)
                source=data/'c02.rdb';source.write_bytes(b'owned-rdb')
                record=server.save(1);subject.check_rdb_input(source,record['sha256'])
                source.write_bytes(b'corrupted-rdb')
                with self.assertRaises(Rejected):subject.check_rdb_input(source,record['sha256'])
                source.write_bytes(b'')
                with self.assertRaises(Rejected):subject.check_rdb_input(source,record['sha256'])

    def test_unconfirmed_cleanup_does_not_turn_green_or_override_body_failure(self):
        # No OS process is involved in the unconfirmed-exit vector.
        for primary in (None,ValueError('BODY_ERROR')):
            with tempfile.TemporaryDirectory() as name:
                server=subject.OwnedRdbRedis.__new__(subject.OwnedRdbRedis)
                server.log=Path(name)/'owned.log';server.stream=server.log.open('xb')
                server.process=mock.Mock(pid=123);server.process.poll.return_value=None
                server.process.wait.side_effect=OSError('UNCONFIRMED')
                if primary is None:
                    with self.assertRaises(Rejected):server.close()
                else:
                    with self.assertRaises(ValueError) as caught:
                        try:raise primary
                        finally:server.close(sys.exception())
                    self.assertIs(primary,caught.exception)
                    self.assertTrue(primary.__notes__)
                actual=json.loads(server.log.with_suffix('.exit.json').read_text())
                self.assertFalse(actual['exitConfirmed']);self.assertEqual(['OSError','OSError'],actual['cleanupErrors'])
    def test_failed_start_preserves_original_oserror_and_records_no_child(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);data=root/'data';data.mkdir();primary=OSError('PRIMARY_START_ERROR')
            with mock.patch.object(subject.subprocess,'Popen',side_effect=primary):
                with self.assertRaises(OSError) as caught:subject.OwnedRdbRedis(Path('never-started'),data,1,'owned')
            self.assertIs(caught.exception,primary)
            actual=json.loads((root/'owned.exit.json').read_text())
            self.assertIsNone(actual['pid']);self.assertIsNone(actual['actual_exit'])
            self.assertEqual('OSError',actual['primaryError'])

    def test_constructor_failure_and_cleanup_failure_preserve_primary_and_reap_real_child(self):
        with tempfile.TemporaryDirectory() as name:
            root=Path(name);data=root/'data';data.mkdir();children=[];real_popen=subprocess.Popen
            primary=ValueError('PRIMARY_VERIFY_ERROR')
            def launch(*args,**kwargs):
                child=real_popen([sys.executable,'-c','import time;time.sleep(30)'],**kwargs)
                children.append(child);real_wait=child.wait;count=0
                def wait(*a,**kw):
                    nonlocal count
                    count+=1
                    if count==1:raise OSError('CLEANUP_WAIT_ERROR')
                    return real_wait(*a,**kw)
                child.wait=wait
                return child
            try:
                with mock.patch.object(subject.subprocess,'Popen',side_effect=launch),mock.patch.object(subject.OwnedRdbRedis,'verify',side_effect=primary):
                    with self.assertRaises(ValueError) as caught:subject.OwnedRdbRedis(Path('owned'),data,1,'owned')
                self.assertIs(caught.exception,primary)
                actual=json.loads((root/'owned.exit.json').read_text())
                self.assertTrue(actual['exitConfirmed']);self.assertEqual(['OSError'],actual['cleanupErrors'])
                self.assertEqual('ValueError',actual['primaryError'])
            finally:
                for child in children:
                    if child.poll() is None:child.kill()
                    child.wait(timeout=10)


if __name__=='__main__': unittest.main()
