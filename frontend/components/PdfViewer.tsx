'use client';

import { useState } from 'react';
import { Document, Page, pdfjs } from 'react-pdf';
import 'react-pdf/dist/Page/AnnotationLayer.css';
import 'react-pdf/dist/Page/TextLayer.css';

// react-pdf renders via pdf.js, which does its parsing on a web worker -
// without pointing it at a worker bundle, every PDF fails to load silently.
pdfjs.GlobalWorkerOptions.workerSrc = new URL('pdfjs-dist/build/pdf.worker.min.mjs', import.meta.url).toString();

interface PdfViewerProps {
  fileUrl: string;
  filename: string;
  pageNumber: number;
  onPageChange: (page: number) => void;
}

export default function PdfViewer({ fileUrl, filename, pageNumber, onPageChange }: PdfViewerProps) {
  const [numPages, setNumPages] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);

  return (
    <div className="flex flex-col h-full">
      <div className="flex items-center justify-between border-b border-black/10 dark:border-white/15 px-3 py-2 text-sm">
        <span className="truncate font-medium" title={filename}>
          {filename}
        </span>
        <div className="flex items-center gap-2 shrink-0">
          <button
            onClick={() => onPageChange(Math.max(1, pageNumber - 1))}
            disabled={pageNumber <= 1}
            className="rounded px-2 py-1 hover:bg-black/5 dark:hover:bg-white/10 disabled:opacity-30"
          >
            ‹
          </button>
          <span className="text-xs tabular-nums">
            {pageNumber}
            {numPages ? ` / ${numPages}` : ''}
          </span>
          <button
            onClick={() => onPageChange(numPages ? Math.min(numPages, pageNumber + 1) : pageNumber + 1)}
            disabled={numPages !== null && pageNumber >= numPages}
            className="rounded px-2 py-1 hover:bg-black/5 dark:hover:bg-white/10 disabled:opacity-30"
          >
            ›
          </button>
        </div>
      </div>

      <div className="flex-1 overflow-auto flex justify-center p-4 bg-black/[.02] dark:bg-white/[.02]">
        {error ? (
          <p className="text-sm text-red-500 self-start">{error}</p>
        ) : (
          <Document
            file={fileUrl}
            onLoadSuccess={({ numPages: n }) => setNumPages(n)}
            onLoadError={(err) => setError(err.message)}
            loading={<p className="text-sm text-black/50 dark:text-white/50">Loading PDF…</p>}
          >
            <Page pageNumber={pageNumber} renderAnnotationLayer renderTextLayer />
          </Document>
        )}
      </div>
    </div>
  );
}
