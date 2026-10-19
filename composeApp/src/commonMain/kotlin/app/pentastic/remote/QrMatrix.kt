package app.pentastic.remote

expect fun generateQrMatrix(content: String, size: Int = 256): List<String>?
