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

export async function exportReport(kind,report){
  if(kind==="accounting"){
    const rows=report.entries.map(e=>[e.date,e.invoice,e.receipt,e.channel,e.reference,e.amount,"KES",e.reconciled?"Y":"N"]);
    const headers=["Date","Invoice","Receipt","Channel","Reference","Amount","Currency","Reconciled"];
    return new Blob([Papa.unparse([headers,...rows],{escapeFormulae:true})],{type:"text/csv"});
  }
  const workbook=new ExcelJS.Workbook();
  for(const key of ["months","drivers","routes","history","plan"]){
    const sheet=workbook.addWorksheet(key);
    const rows=key==="plan"?[report.plan]:report[key];
    if(!rows.length)continue;
    const fields=Object.keys(rows[0]);
    sheet.columns=fields.map(k=>({header:k,key:k,width:22}));
    for(const row of rows)sheet.addRow(fields.map(k=>row[k]??""));
    sheet.getRow(1).font={bold:true};
    sheet.views=[{state:"frozen",ySplit:1}];
  }
  return new Blob([await workbook.xlsx.writeBuffer()],{type:"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"});
}

// Inspect a minimized statement locally. Never send a raw bank statement to Firebase.
export async function matchBank(file,entries){
  if(!file?.size||file.size>524288)throw Error("Select a CSV under 512 KB.");
  const csv=Papa.parse(await file.text(),{header:true,skipEmptyLines:"greedy",delimiter:",",
    transformHeader:s=>s.trim().toLowerCase()});
  const fields=csv.meta.fields||[];
  if(csv.errors.length||fields.length!==3||!["reference","amount","currency"].every(k=>fields.includes(k))||
    !csv.data.length||csv.data.length>500)throw Error("Use reference, amount and currency columns with up to 500 rows.");
  const seen=new Map(),ledger=new Map(entries.filter(e=>e.channel==="bank").map(e=>[e.reference,e]));
  const rows=csv.data.map(row=>{
    const reference=row.reference.trim().toUpperCase();
    seen.set(reference,(seen.get(reference)||0)+1);
    if(!/^[A-Z0-9][A-Z0-9_-]{3,47}$/.test(reference)||!/^[-]?[1-9]\d{0,7}(\.00)?$/.test(row.amount.trim())||
      row.currency.trim().toUpperCase()!=="KES")throw Error("Check bank references and signed whole KES amounts.");
    return {reference,amount:Number(row.amount)};
  });
  return rows.map(row=>{
    const entry=ledger.get(row.reference);
    const status=seen.get(row.reference)>1?"Duplicate in file":!entry?"Missing receipt":
      entry.amount!==row.amount?"Amount differs":entry.reconciled?"Already checked":"Match";
    return {...row,status,entry:status==="Match"?entry.id:null};
  });
}
