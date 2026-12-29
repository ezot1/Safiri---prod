import Papa from "papaparse";
import ExcelJS from "exceljs";
export const columns = {
  buses:["plate","capacity"], drivers:["name","phone","email"], attendants:["name","phone"],
  parents:["name","phone"], students:["admission","name","guardian"]
};
export async function template(kind, format) {
  const fields = columns[kind];
  if (format === "csv") return new Blob([Papa.unparse([fields])+"\r\n"],{type:"text/csv"});
  const book = new ExcelJS.Workbook();
  const sheet = book.addWorksheet(kind);
  sheet.columns = fields.map(header=>({header,width:30,style:{numFmt:"@"}}));
  sheet.getRow(1).font = {bold:true};
  return new Blob([await book.xlsx.writeBuffer()],{type:"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"});
}
export async function parseFile(file,kind) {
  if (!file || !file.size || file.size > 524288) throw Error("Choose a CSV or XLSX up to 512 KB.");
  let grid;
  if (/\.csv$/i.test(file.name)) {
    const parsed = Papa.parse(await file.text(),{delimiter:",",skipEmptyLines:"greedy"});
    if (parsed.errors.length) throw Error("Check the quoting in the CSV file.");
    grid=parsed.data;
  } else if (/\.xlsx$/i.test(file.name)) {
    const book = new ExcelJS.Workbook();
    await book.xlsx.load(await file.arrayBuffer());
    const sheet = book.worksheets[0];
    if (!sheet || book.worksheets.length!==1 || sheet.rowCount>101 || sheet.columnCount>10)
      throw Error("Use one sheet with up to 100 data rows.");
    grid=[];
    sheet.eachRow(row=>{
      const cells=[];
      row.eachCell({includeEmpty:true},cell=>{
        if (cell.type === ExcelJS.ValueType.Formula) throw Error("Replace formulas with values.");
        cells.push(cell.text.trim());
      });
      grid.push(cells);
    });
  } else throw Error("Choose a CSV or XLSX file.");
  const fields=columns[kind];
  if (grid.length<2 || grid.length>101 || grid[0].map(s=>s.trim().toLowerCase()).join(",")!==fields.join(","))
    throw Error("Use the "+kind+" template with 1 to 100 data rows.");
  return grid.slice(1).map((cells,index)=>{
    if (cells.length>fields.length) throw Error("Extra columns on row "+(index+2));
    return Object.fromEntries(fields.map((key,i)=>[key,String(cells[i]??"").trim()]));
  });
}
