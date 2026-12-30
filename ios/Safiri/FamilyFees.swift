import SwiftUI

struct FamilyStatement: Decodable {
    struct Invoice: Decodable, Identifiable {
        let id, name, term, status, due: String
        let total, paid, balance: Int
        let reminder: String?
    }
    struct Receipt: Decodable {
        let invoice, receipt, date, channel: String
        let amount: Int
    }
    let invoices: [Invoice]
    let receipts: [Receipt]
}

struct FamilyFees: View {
    @ObservedObject var session: Session
    @State private var open = false
    @State private var statement: FamilyStatement?
    @State private var mode:String?
    @State private var failed = false

    var body: some View {
        DisclosureGroup(session.sw ? "Ada na risiti" : "Transport fees and receipts", isExpanded: $open) {
            if let statement {
                if statement.invoices.isEmpty { Text("No transport invoices.") }
                ForEach(statement.invoices) { bill in
                    VStack(alignment: .leading, spacing: 6) {
                        Text(bill.name + " • " + bill.term).font(.headline)
                        Text(bill.status + " • " + bill.due)
                        Text("KES \(bill.total) • Paid \(bill.paid) • Balance \(bill.balance)")
                        if let reminder = bill.reminder, bill.balance > 0 {
                            Text("School reminder • " + reminder)
                        }
                        if bill.balance>0, let mode {
                            FeeCheckout(session:session,bill:bill,mode:mode)
                        }
                        ForEach(statement.receipts.filter { $0.invoice == bill.id }, id: \.receipt) { entry in
                            Text("\(entry.date) • \(entry.channel) • KES \(entry.amount)")
                            Text(entry.receipt).font(.caption).textSelection(.enabled)
                        }
                    }
                }
            } else if failed {
                Text("Fees unavailable. Contact your school.")
            } else {
                ProgressView()
            }
        }
        .task(id: open) {
            mode = nil
            statement = nil
            failed = false
            guard open else { return }
            let result = await session.fees()
            guard !Task.isCancelled else { return }
            statement = result
            failed = result == nil
            if result != nil {
                let value=await session.checkout()
                if !Task.isCancelled {mode=value}
            }
        }
    }
}

private struct FeeCheckout: View {
    @ObservedObject var session: Session
    let bill: FamilyStatement.Invoice
    let mode: String
    @Environment(\.openURL) private var openURL
    @State private var amount = ""
    @State private var busy = false
    @State private var notice = ""
    var body: some View {
        TextField("Instalment in KES",text:$amount).keyboardType(.numberPad)
            .onAppear {amount=String(bill.balance)}
            .disabled(busy)
        Button(mode=="sandbox" ? "Open test checkout":"Continue to Pesapal"){
            guard let value=Int(amount),value>0,value<=bill.balance else {return}
            busy=true
            Task {
                defer {busy=false}
                let expected=mode=="sandbox" ? "cybqa.pesapal.com":"pay.pesapal.com"
                guard let reply=await session.checkout(bill.id,amount:value,mode:mode),
                      let url=URL(string:reply),url.scheme=="https",url.host==expected else {
                    notice="Check receipts or contact the school before retrying."
                    return
                }
                openURL(url)
                notice=mode=="sandbox" ? "Test only. Balance stays unchanged.":"Reopen receipts before retrying."
            }
        }.buttonStyle(.bordered).disabled(busy || (Int(amount) ?? 0)<1 || (Int(amount) ?? 0)>bill.balance)
        if !notice.isEmpty { Text(notice) }
    }
}
