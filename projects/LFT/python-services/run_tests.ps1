$python = "c:\Users\oscar\projects\LORIGINAL\projects\LFT\python-services\.venv\Scripts\python.exe"
$testFile = "tests/test_analysis_service.py"
Set-Location "c:\Users\oscar\projects\LORIGINAL\projects\LFT\python-services"
& $python -m pip install pytest --quiet 2>&1
& $python -m pytest $testFile -v --tb=short 2>&1
