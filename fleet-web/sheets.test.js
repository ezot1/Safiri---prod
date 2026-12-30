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

test("report export keeps numeric balances and treats labels as text",async()=>{
  const {exportReport}=await import("./sheets.js");
  const book=new ExcelJS.Workbook();
  const data={months:[{name:"2027-02",fees:4000}],drivers:[{driver:"=1+1"}],routes:[],history:[],plan:{status:"trial"}};
  await book.xlsx.load(await (await exportReport("workbook",data)).arrayBuffer());
  assert.equal(book.getWorksheet("months").getCell("B2").value,4000);
  assert.equal(book.getWorksheet("drivers").getCell("A2").type,ExcelJS.ValueType.String);
  const csv=await (await exportReport("accounting",{entries:[{reference:"=2",amount:-125}]})).text();
  assert.ok(csv.includes("'=2")&&csv.includes("-125"));
});

test("local bank matching excludes duplicates, unrelated channels, foreign amounts and mismatches",async()=>{
  const {matchBank}=await import("./sheets.js");
  const file=s=>new File(["reference,amount,currency\n"+s],"bank.csv");
  const entries=["BANK1","BANK2","BANK3","BANK4"].map((reference,i)=>({reference,id:i+1,channel:i===3?"mpesa":"bank",amount:500}));
  const result=await matchBank(file("bank1,500.00,KES\nBANK2,500,KES\nBANK2,500,KES\nBANK3,450,KES\nBANK4,500,KES"),entries);
  assert.deepEqual(result.map(r=>r.entry),[1,null,null,null,null]);
  await assert.rejects(matchBank(file("BANK1,500,USD"),entries));
});
