from playwright.sync_api import sync_playwright,expect
import os
with sync_playwright() as engine:
    browser=engine.chromium.launch()
    page=browser.new_page()
    page.goto('http://127.0.0.1:8091/')
    if os.environ.get('EXPECT_REACT'):
        assert page.evaluate('typeof window.mountOverview') == 'function'
    page.get_by_label('Operator key').fill(os.environ['PULSE_KEY'])
    page.get_by_role('button',name='Sign in').click()
    expect(page.get_by_text('Service overview')).to_be_visible()
    expect(page.get_by_role('row').filter(has_text='PulseOps health')).to_contain_text('Operational',timeout=20000)
    page.get_by_role('button',name='Checkout API').click()
    page.get_by_text('Simulate outage').click()
    expect(page.get_by_text('Down',exact=True)).to_be_visible(timeout=18000)
    page.get_by_role('button',name='Incidents').click()
    expect(page.get_by_role('heading',name='Checkout API',exact=False)).to_contain_text('503')
    page.get_by_role('button',name='Acknowledge',exact=True).click()
    expect(page.get_by_text('Acknowledged',exact=True)).to_be_visible()
    page.get_by_role('button',name='Monitors').click()
    page.get_by_role('button',name='Checkout API').click()
    page.get_by_text('Restore',exact=True).click()
    expect(page.get_by_text('Down',exact=True)).to_have_count(0,timeout=18000)
    page.get_by_role('button',name='Incidents').click()
    expect(page.get_by_text('Resolved',exact=True)).to_be_visible()
    page.set_viewport_size({'width':390,'height':844})
    page.goto('http://127.0.0.1:8091/status')
    expect(page.get_by_text('All systems operational')).to_be_visible(timeout=15000)
    browser.close()
