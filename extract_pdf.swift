import Foundation
import PDFKit

if CommandLine.arguments.count < 2 {
    print("Usage: extract_pdf.swift <path_to_pdf>")
    exit(1)
}

let pdfPath = CommandLine.arguments[1]
let url = URL(fileURLWithPath: pdfPath)

if let pdf = PDFDocument(url: url) {
    if let text = pdf.string {
        print(text)
    } else {
        print("Could not extract text.")
    }
} else {
    print("Could not load PDF.")
}
