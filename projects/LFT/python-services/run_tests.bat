@echo off
cd /d "c:\Users\oscar\projects\LORIGINAL\projects\LFT\python-services"
"c:\Users\oscar\projects\LORIGINAL\projects\LFT\python-services\.venv\Scripts\python.exe" -m pytest tests/test_analysis_service.py -v --tb=short
