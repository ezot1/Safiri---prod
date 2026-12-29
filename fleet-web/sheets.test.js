import test from "node:test";
import assert from "node:assert/strict";
import {template,columns,parseFile} from "./sheets.js";
import ExcelJS from "exceljs";

test("every Excel template retains its headers and text phone numbers",async()=>{
  for(const [kind,keys] of Object.entries(columns)){
    const book=new ExcelJS.Workbook();
    await book.xlsx.load(await (await template(kind,"xlsx")).arrayBuffer());
    book.worksheets[0].addRow(keys.map(()=>"0700000000"));
    const result=await parseFile(new File([await book.xlsx.writeBuffer()],"school.xlsx"),kind);
    assert.deepEqual(Object.values(result[0]),keys.map(()=>"0700000000"));
  }
});
test("quoted CSV, extra columns, wrong template and row limits",async()=>{
  const csv=s=>new File([s],"school.csv");
  const good='name,phone\n"Example, A",0700000000';
  assert.equal((await parseFile(csv(good),"parents"))[0].name,"Example, A");
  await assert.rejects(parseFile(csv(good+",unknown"),"parents"));
  await assert.rejects(parseFile(csv(good),"drivers"));
  await assert.rejects(parseFile(csv("name,phone\n"+"Test,0700000000\n".repeat(101)),"parents"));
});
test("reject spreadsheet formulas",async()=>{
  const book=new ExcelJS.Workbook();
  const sheet=book.addWorksheet("buses");
  sheet.addRow(columns.buses);
  sheet.addRow(["KDB 001A",{formula:"1+1",result:2}]);
  await assert.rejects(parseFile(new File([await book.xlsx.writeBuffer()],"fleet.xlsx"),"buses"),/formulas/);
});
