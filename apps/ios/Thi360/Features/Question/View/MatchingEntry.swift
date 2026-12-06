import Foundation

struct MatchingEntry: Identifiable {
    let id: String
    let mark: String
    let document: RichDocument
    let spoken: String

    init(_ item: MatchingSideItem, mark: String) {
        id = item.id
        self.mark = mark
        document = RichHTMLParser.parse(item.content)
        spoken = document.blocks.map(\.spoken).joined(separator: " ")
    }
}

private extension Array where Element == RichInline {
    var spoken: String {
        map { run in
            switch run {
            case let .text(value, _): value
            case let .formula(formula): formula.source
            case let .image(image): image.alt
            case let .labeledUnderline(label, children): children.spoken + " " + label
            case let .blank(ordinal): String(ordinal)
            case let .slot(id): id
            case .lineBreak: " "
            }
        }.joined()
    }
}

private extension RichBlock {
    var spoken: String {
        switch self {
        case let .paragraph(runs): runs.spoken
        case let .formulaBlock(formula): formula.source
        case let .imageFigure(image, _, _, caption, sources):
            ([image.alt, caption?.spoken ?? ""] + sources.map(\.spoken)).joined(separator: " ")
        case let .list(_, items): items.flatMap(\.blocks).map(\.spoken).joined(separator: " ")
        case let .quote(quote):
            (quote.paragraphs + [quote.footer ?? [], quote.source ?? []]).map(\.spoken).joined(separator: " ")
        case let .table(table), let .crossFigure(table):
            table.rows.flatMap(\.cells).flatMap(\.blocks).map(\.spoken).joined(separator: " ")
        case let .dataTableFigure(caption, table, notes, sources):
            ([caption?.spoken ?? "", RichBlock.table(table).spoken] + (notes + sources).map(\.spoken)).joined(separator: " ")
        }
    }
}
