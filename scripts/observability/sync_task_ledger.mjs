import fs from 'node:fs/promises';
import { FileBlob, SpreadsheetFile } from '@oai/artifact-tool';

const workbook = await SpreadsheetFile.importXlsx(await FileBlob.load('before.xlsx'));
const changes = JSON.parse(await fs.readFile('changes.json', 'utf8'));
for (const [name, cells] of Object.entries(changes)) {
    const sheet = workbook.worksheets.getItem(name);
    for (const [address, value] of Object.entries(cells)) {
        sheet.getRange(address).values = [[value]];
    }
}
const output = await SpreadsheetFile.exportXlsx(workbook);
await output.save('next.xlsx');
