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
            statement = nil
            failed = false
            guard open else { return }
            let result = await session.fees()
            guard !Task.isCancelled else { return }
            statement = result
            failed = result == nil
        }
    }
}
