"""One approved GM01 workbook migration, preserving all existing metric cells.

Writes a create-only candidate, never the source workbook. ID and source SHA must
match the frozen approval baseline. The original Java generator remains authoritative.
"""
import argparse
import copy
import hashlib
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[2]
NS = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'
ET.register_namespace('', NS)
Q = '{'+NS+'}'

DEFINITION = ('进入Core实际工具执行并结束的总次数，正常返回或执行异常各计一次；'
              '等待、确认轨取消、执行前跳过及缺可信执行身份不计。'
              '不表示资金成功、业务成功率或外部副作用exactly-once。')
DESCRIPTION = '受治理工具终态执行计数；包含正常返回与执行异常，排除执行前跳过。'
FIELDS = {
    '指标ID': 'AGT-020', '一级维度': 'Agent执行与工具链', '二级维度': '工具执行',
    '指标名称': '工具实际终态执行总数', '定义/口径': DEFINITION,
    '指标命名': 'ai.agent.tool.execution.count', '指标类型': '计数',
    '层级': 'L2-运行分析', '观测粒度': '工具执行', '分子': '-', '分母': '-',
    '单位': '{call}', '统计窗口': '分钟/小时/日', '聚合方式': 'Sum', '关键切片': 'tool_name',
    '数据平面': 'Metrics', '数据来源': 'A1 Core可信工具执行回调', '实现方式': '原生边界适配采集',
    '实时性': '实时/准实时', '优先级': '中', '是否告警': '否', '指标方向': '仅观察',
    '目标/阈值': '【WAITING_SOURCE】仅观察，生产采集链待验', '脱敏/安全级别': '内部', '责任域': '观测平台/Agent适配层',
    '评估/标注要求': '仅注册工具名；禁止会话/调用/操作ID及用户内容作为标签。',
    '版本': 'gm01-2026-10-31', '备注': '用户已批准计数；Meter/OTLP/平台链未准出，保持WAITING_SOURCE。时长另审。',
    '指标ID命名域': 'AI Agent application metric', '原生支持判定': '非原生/自定义',
    '原生支持框架/协议': 'openJiuwen Core工具执行回调', '原生起始支持版本': '固定候选源锁',
    '原生观测/指标名称': 'bank.jiuwen.tool.execution.count',
    '原生支持证据': 'demo/mobile-bank-jiuwen-java/adapter/business-result/src/main/java/com/bankdemo/jiuwen/result/meter/NativeExecutionMeterRail.java',
    '原生支持说明': 'invocation加ordinal去重；唯一owner为A1，其它同边界counter只观察不入此真值。',
    '来源D视图': 'D3_Agent工具链', '高亮标记': '橙', '高亮类别': 'gold',
    '物理Instrument描述': DESCRIPTION, '状态': '定义已批准/生产采集待验',
}


def cell_value(cell, shared):
    if cell.get('t') == 'inlineStr':
        return ''.join(cell.find(Q+'is').itertext())
    value = cell.findtext(Q+'v', '')
    return shared[int(value)] if cell.get('t') == 's' and value else value


def patch_sheet(raw, shared, header_number, template_number, target_number, old_last):
    parsed = ET.fromstring(raw)
    data = parsed.find(Q+'sheetData')
    rows = {int(row.get('r')): row for row in data}
    if target_number in rows:
        if any(cell_value(c, shared).strip() for c in rows[target_number]):
            raise ValueError('APPROVED_TARGET_ROW_NOT_EMPTY')
    header = {re.sub(r'\d+$', '', cell.get('r')): cell_value(cell, shared) for cell in rows[header_number]}
    styles = {re.sub(r'\d+$', '', cell.get('r')): cell.get('s') for cell in rows[template_number]}
    row = ET.Element(Q+'row', {**rows[template_number].attrib, 'r': str(target_number), 'ht': '105', 'customHeight': '1'})
    for column, title in header.items():
        attrs = dict(r=column+str(target_number), t='inlineStr')
        if styles.get(column) is not None:
            attrs['s'] = styles[column]
        cell = ET.SubElement(row, Q+'c', attrs)
        inline = ET.SubElement(cell, Q+'is')
        text = ET.SubElement(inline, Q+'t')
        text.text = FIELDS.get(title, '')
    rendered = ET.tostring(row, encoding='unicode')
    source = raw.decode('utf-8')
    if target_number in rows:
        pattern = r'<(?:\w+:)?row\b[^>]*\br="'+str(target_number)+r'"[^>]*(?:/>|>.*?</(?:\w+:)?row>)'
        source, count = re.subn(pattern, lambda _: rendered, source, count=1, flags=re.S)
        if count != 1:
            raise ValueError('TARGET_ROW_REPLACEMENT_FAILED')
    else:
        endings = list(re.finditer(r'</(?:\w+:)?sheetData>', source))
        if len(endings) != 1:
            raise ValueError('SHEET_DATA_SHAPE')
        closing = endings[0]
        source = source[:closing.start()]+rendered+source[closing.start():]
    if target_number > old_last:
        source = re.sub(r'(<(?:\w+:)?(?:dimension|autoFilter)\b[^>]*\bref="[^\"]*?[A-Z]+)'+str(old_last)+r'(")',
                        lambda m: m[1]+str(target_number)+m[2], source)
    return source.encode('utf-8')


def migrate(source, output):
    baseline = json.loads((ROOT/'docs/tests/observability/evidence/jiuwen-r37-gm01-catalog-review-1031/catalog-inventory.json').read_text(encoding='utf-8'))
    raw = source.read_bytes()
    if hashlib.sha256(raw).hexdigest() != baseline['actualWorkbookSha256']:
        raise ValueError('APPROVED_WORKBOOK_BASELINE_CHANGED')
    ids = [row['id'] for row in baseline['metrics']]
    if len(ids) != len(set(ids)) or len(ids) != 96 or FIELDS['指标ID'] in ids:
        raise ValueError('APPROVED_ID_ALLOCATION_INVALID')
    with zipfile.ZipFile(source) as original:
        shared = [''.join(item.itertext()) for item in ET.fromstring(original.read('xl/sharedStrings.xml'))] if 'xl/sharedStrings.xml' in original.namelist() else []
        changed = {}
        for part, header, template, target, last in [
            ('xl/worksheets/sheet4.xml', 2, 36, 99, 266),
            ('xl/worksheets/sheet7.xml', 2, 6, 10, 9),
            ('xl/worksheets/sheet17.xml', 1, 72, 98, 97),
        ]:
            changed[part] = patch_sheet(original.read(part), shared, header, template, target, last)
        # Existing formulas stay intact; spreadsheet applications must recompute their caches.
        workbook = original.read('xl/workbook.xml').decode('utf-8')
        if not re.search(r'<(?:\w+:)?calcPr\b', workbook):
            closing = re.search(r'</(\w+:)?workbook>', workbook)
            if closing is None:
                raise ValueError('WORKBOOK_CALCULATION_METADATA')
            workbook = workbook[:closing.start()]+'<'+(closing[1] or '')+'calcPr fullCalcOnLoad="1" forceFullCalc="1"/>'+workbook[closing.start():]
        workbook = re.sub(r'<(\w+:)?calcPr\b[^>]*/>',
                          lambda m: '<'+(m[1] or '')+'calcPr fullCalcOnLoad="1" forceFullCalc="1"/>', workbook)
        for name, last, target in [('D3_Agent工具链', 9, 10), ('指标主数据', 97, 98)]:
            workbook = re.sub(r"('"+re.escape(name)+r"'!\$?[A-Z]+\$?\d+:\$?[A-Z]+\$?)"+str(last)+r'(?=<)',
                              lambda m: m[1]+str(target), workbook)
        changed['xl/workbook.xml'] = workbook.encode('utf-8')
        with output.open('xb') as handle:
            with zipfile.ZipFile(handle, 'w') as candidate:
                for entry in original.infolist():
                    candidate.writestr(copy.copy(entry), changed.get(entry.filename, original.read(entry.filename)))
    with zipfile.ZipFile(source) as before, zipfile.ZipFile(output) as after:
        if before.namelist() != after.namelist() or after.testzip() is not None:
            raise ValueError('WORKBOOK_ZIP_INTEGRITY')
        differences = [name for name in before.namelist() if before.read(name) != after.read(name)]
        if set(differences) != set(changed):
            raise ValueError('UNEXPECTED_WORKBOOK_PART_CHANGE')
    return dict(allocatedId=FIELDS['指标ID'], previousCount=96, nextCount=97, changedParts=differences,
                sourceSha256=hashlib.sha256(raw).hexdigest(), candidateSha256=hashlib.sha256(output.read_bytes()).hexdigest())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', required=True, type=Path)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    print(json.dumps(migrate(args.source, args.output), ensure_ascii=False))


if __name__ == '__main__':
    main()
